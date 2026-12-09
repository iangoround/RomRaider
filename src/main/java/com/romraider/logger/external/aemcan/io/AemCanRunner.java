/*
 * RomRaider Open-Source Tuning, Logging and Reflashing
 * Copyright (C) 2006-2026 RomRaider.com
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program; if not, write to the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 */

package com.romraider.logger.external.aemcan.io;

import java.util.List;

import com.romraider.io.j2534.api.ConfigItem;
import com.romraider.io.j2534.api.J2534;
import com.romraider.io.j2534.api.J2534Exception;
import com.romraider.io.j2534.api.J2534Impl;
import com.romraider.io.j2534.api.J2534Impl.Config;
import com.romraider.io.j2534.api.J2534Impl.Protocol;
import com.romraider.io.j2534.api.J2534Impl.TxFlags;
import com.romraider.io.j2534.api.Version;
import com.romraider.logger.external.aemcan.plugin.AemCanDataItem;
import com.romraider.logger.external.core.Stoppable;
import org.apache.log4j.Logger;
import static org.apache.log4j.Logger.getLogger;

/**
 * AEM 30-0334 X-Series UEGO wideband OBD poller via J2534.
 *
 * The gauge emulates an OBD ECU (default ECU #6): request CAN ID 0x7E6,
 * response CAN ID 0x7EE, PID 0x24 (O2 sensor 1, wide range). The reply is an
 * ISO-TP single frame:
 *
 *   [4-byte CAN ID][PCI] 41 24 <A> <B> <C> <D>
 *
 * Lambda = ((A << 8) | B) / 32768 (verified against the gauge display).
 * C/D are the PID's oxygen voltage field and read 0 on this gauge.
 *
 * This is the same path ECU-Link validated with the Tactrix OpenPort 2.0.
 * The AEMnet broadcast path (29-bit IDs 0x180-0x18F) is not used: the gauge's
 * AEMnet pair is not wired to the vehicle CAN bus.
 *
 * Note on device sharing: this runner opens its own J2534 device/channel. If
 * RomRaider's SSM connection already holds the OpenPort and the driver refuses
 * a second channel, PassThruConnect fails; the error is logged. In that case
 * log the AEM without the ECU connection, or use the ECU-side bridge channels.
 */
public final class AemCanRunner implements Stoppable {
    private static final Logger LOGGER = getLogger(AemCanRunner.class);

    // OBD addressing for the AEM gauge (default ECU #6)
    private static final int ECU_NUMBER = 6;
    private static final int REQUEST_ID = 0x7E0 + ECU_NUMBER;       // 0x7E6
    private static final int RESPONSE_ID = REQUEST_ID + 8;          // 0x7EE
    private static final int OBD_MODE = 0x01;
    private static final int OBD_PID = 0x24;

    private static final int CAN_BAUD = 500000;
    private static final long WRITE_TIMEOUT_MS = 2000L;
    private static final long READ_TIMEOUT_MS = 100L;
    private static final long POLL_PERIOD_MS = 100L;

    private static final int CAN_ID_LEN = 4;
    private static final double LAMBDA_SCALE = 1.0 / 32768.0;
    private static final double LAMBDA_MIN = 0.40;
    private static final double LAMBDA_MAX = 2.00;

    // Sensor state published to the data items: OBD only tells us valid/invalid.
    private static final int STATE_RUN = 6;
    private static final int STATE_INVALID = 0;
    private static final int FLAG_DATA_VALID = 0x80;

    private J2534 api;
    private final List<AemCanDataItem> dataItems;
    private final String libraryName;
    private boolean stop;

    private int deviceId = -1;
    private int channelId = -1;
    private int filterId = -1;

    public AemCanRunner(List<AemCanDataItem> dataItems, String libraryName) {
        this.dataItems = dataItems;
        this.libraryName = (libraryName != null && !libraryName.isEmpty())
                ? libraryName : "op20pt32";
        this.api = null; // initialized in run()
    }

    @Override
    public void run() {
        try {
            api = new J2534Impl(Protocol.ISO15765, libraryName);

            deviceId = api.open();
            if (deviceId < 0) {
                LOGGER.error("Failed to open J2534 device: " + libraryName);
                return;
            }
            LOGGER.info("J2534 device opened: " + libraryName + " (ID: " + deviceId + ")");

            Version ver = api.readVersion(deviceId);
            LOGGER.info("J2534 Version - Firmware: " + ver.firmware +
                    ", DLL: " + ver.dll + ", API: " + ver.api);

            channelId = api.connect(deviceId, 0, CAN_BAUD);
            if (channelId < 0) {
                LOGGER.error("Failed to connect ISO15765 channel");
                api.close(deviceId);
                deviceId = -1;
                return;
            }
            LOGGER.info("ISO15765 channel connected (ID: " + channelId +
                    ", baud: " + CAN_BAUD + ")");

            api.setConfig(channelId,
                    new ConfigItem(Config.LOOPBACK.getValue(), 0),
                    new ConfigItem(Config.ISO15765_BS.getValue(), 0),
                    new ConfigItem(Config.ISO15765_STMIN.getValue(), 0));

            final byte[] mask = {
                    (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
            };
            final byte[] pattern = canIdBytes(RESPONSE_ID);
            final byte[] flowControl = canIdBytes(REQUEST_ID);

            filterId = api.startFlowCntrlFilter(
                    channelId, mask, pattern, flowControl,
                    TxFlags.ISO15765_FRAME_PAD);
            if (filterId < 0) {
                LOGGER.error("Failed to set ISO15765 flow-control filter");
                api.disconnect(channelId);
                channelId = -1;
                api.close(deviceId);
                deviceId = -1;
                return;
            }
            LOGGER.info(String.format(
                    "OBD wideband poll configured: request 0x%03X, response 0x%03X, PID 0x%02X (filter %d)",
                    REQUEST_ID, RESPONSE_ID, OBD_PID, filterId));

            int consecutiveTimeouts = 0;
            while (!stop) {
                pollOnce();
                if (lastReply) {
                    consecutiveTimeouts = 0;
                } else {
                    consecutiveTimeouts++;
                    if (consecutiveTimeouts == 1 || consecutiveTimeouts % 20 == 0) {
                        LOGGER.debug("No AEM OBD reply for " + consecutiveTimeouts + " polls");
                    }
                }
                try {
                    Thread.sleep(POLL_PERIOD_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            LOGGER.info("AEM OBD polling loop stopped");

        } catch (J2534Exception e) {
            LOGGER.error("J2534 initialization error: " + e.getMessage(), e);
        } catch (Throwable t) {
            LOGGER.error("Fatal error in AEM CAN runner", t);
        } finally {
            cleanup();
        }
    }

    private boolean lastReply;

    private void pollOnce() {
        lastReply = false;

        final byte[] request = new byte[CAN_ID_LEN + 2];
        System.arraycopy(canIdBytes(REQUEST_ID), 0, request, 0, CAN_ID_LEN);
        request[CAN_ID_LEN] = (byte) OBD_MODE;
        request[CAN_ID_LEN + 1] = (byte) OBD_PID;

        try {
            api.writeMsg(channelId, request, WRITE_TIMEOUT_MS,
                    TxFlags.ISO15765_FRAME_PAD);
        } catch (J2534Exception e) {
            LOGGER.warn("OBD request write failed: " + e.getMessage());
            return;
        }

        final byte[] response;
        try {
            response = api.readMsg(channelId, 1, READ_TIMEOUT_MS);
        } catch (J2534Exception e) {
            if (isTimeout(e)) {
                return;
            }
            LOGGER.warn("J2534 read error: " + e.getMessage());
            return;
        } catch (Throwable t) {
            LOGGER.error("Error reading CAN message", t);
            return;
        }

        if (response == null || response.length == 0) {
            return;
        }
        lastReply = parseObdReply(response);
    }

    private static boolean isTimeout(J2534Exception e) {
        String message = e.getMessage();
        return message != null && message.contains("timeout");
    }

    /**
     * Decode one ISO1574 reply. The OpenPort 2.0 prepends the 4-byte CAN ID to
     * the payload; both the header-present and header-absent layouts are
     * accepted so the parser is not tied to one DLL behaviour.
     */
    private boolean parseObdReply(byte[] msg) {
        int offset = 0;
        if (msg.length >= CAN_ID_LEN + 2) {
            int canId = ((msg[0] & 0xFF) << 24) | ((msg[1] & 0xFF) << 16) |
                        ((msg[2] & 0xFF) << 8) | (msg[3] & 0xFF);
            if (canId == RESPONSE_ID) {
                offset = CAN_ID_LEN;
            }
        }

        // Locate the positive response "41 <pid>" (a PCI byte may precede it).
        int index = -1;
        for (int i = offset; i + 3 < msg.length && i < offset + 3; i++) {
            if ((msg[i] & 0xFF) == 0x41 && (msg[i + 1] & 0xFF) == OBD_PID) {
                index = i;
                break;
            }
        }
        if (index < 0 || index + 3 >= msg.length) {
            if (LOGGER.isTraceEnabled()) {
                LOGGER.trace("Ignoring non-AEM OBD reply: " + toHex(msg));
            }
            return false;
        }

        final int raw = ((msg[index + 2] & 0xFF) << 8) | (msg[index + 3] & 0xFF);
        final double lambda = raw * LAMBDA_SCALE;
        final boolean valid = lambda >= LAMBDA_MIN && lambda <= LAMBDA_MAX;

        for (AemCanDataItem item : dataItems) {
            item.setCanData(
                    valid ? lambda : 0.0,
                    0.0,                       // oxygen voltage field (unused)
                    0.0,                       // system volts (AEMnet only)
                    0.0,                       // heater volts (AEMnet only)
                    valid ? STATE_RUN : STATE_INVALID,
                    valid ? FLAG_DATA_VALID : 0);
        }

        if (LOGGER.isTraceEnabled()) {
            LOGGER.trace(String.format(
                    "AEM OBD raw=0x%04X lambda=%.4f%s",
                    raw, lambda, valid ? "" : " (out of range)"));
        }
        return valid;
    }

    private static byte[] canIdBytes(int canId) {
        return new byte[] {
                (byte) (canId >>> 24), (byte) (canId >>> 16),
                (byte) (canId >>> 8), (byte) canId
        };
    }

    private static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (byte b : data) {
            sb.append(String.format("%02X ", b & 0xFF));
        }
        return sb.toString().trim();
    }

    @Override
    public void stop() {
        stop = true;
    }

    private void cleanup() {
        if (api == null) return;

        try {
            if (filterId >= 0 && channelId >= 0) {
                api.stopMsgFilter(channelId, filterId);
                LOGGER.debug("ISO15765 filter stopped");
            }
        } catch (Throwable t) {
            LOGGER.warn("Error stopping ISO15765 filter", t);
        }

        try {
            if (channelId >= 0) {
                api.clearBuffers(channelId);
                api.disconnect(channelId);
                LOGGER.debug("ISO15765 channel disconnected");
            }
        } catch (Throwable t) {
            LOGGER.warn("Error disconnecting ISO15765 channel", t);
        }

        try {
            if (deviceId >= 0) {
                api.close(deviceId);
                LOGGER.debug("J2534 device closed");
            }
        } catch (Throwable t) {
            LOGGER.warn("Error closing J2534 device", t);
        }
    }
}
