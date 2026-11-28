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

import com.romraider.io.j2534.api.J2534;
import com.romraider.io.j2534.api.J2534Exception;
import com.romraider.io.j2534.api.J2534Impl;
import com.romraider.io.j2534.api.J2534Impl.Protocol;
import com.romraider.io.j2534.api.J2534Impl.TxFlags;
import com.romraider.io.j2534.api.Version;
import com.romraider.logger.external.aemcan.plugin.AemCanDataItem;
import com.romraider.logger.external.core.Stoppable;
import org.apache.log4j.Logger;
import static org.apache.log4j.Logger.getLogger;

/**
 * AEMnet reader for AEM X-Series UEGO widebands (30-03XX) via J2534.
 *
 * AEMnet specification (AEMnet CAN bus protocol document, and the 30-0300
 * owner's manual):
 *   29-bit identifiers, 500 kbit/s, 8 data bytes, big-endian multi-byte data.
 *   X-Series UEGO broadcasts every 10 ms (100 Hz) on IDs 0x00000180-0x0000018F.
 *
 *   bytes 0-1  Lambda, unsigned 16-bit, 0.0001 Lambda/bit
 *   bytes 2-3  Oxygen, signed 16-bit, 0.001 %/bit
 *   byte  4    System volts, unsigned 8-bit, 0.1 V/bit
 *   byte  5    Heater volts, unsigned 8-bit, 0.1 V/bit
 *   byte  6    bit 7 = Lambda data valid (other bits identify the sensor)
 *   byte  7    bits 0-4 = sensor state, bit 6 = sensor fault, bit 7 = fatal
 *
 * J2534 PASSTHRU_MSG carries the 29-bit CAN ID in the first four bytes of its
 * data array, followed by the eight payload bytes. RomRaider's J2534Impl
 * readMsg() returns exactly those bytes - there is no 16-byte C-struct header.
 */
public final class AemCanRunner implements Stoppable {
    private static final Logger LOGGER = getLogger(AemCanRunner.class);

    // AEM X-Series UEGO broadcast ID range (29-bit AEMnet)
    private static final int AEM_CAN_ID_MIN = 0x00000180;
    private static final int AEM_CAN_ID_MAX = 0x0000018F;

    // CAN ID mask/pattern for 0x00000180..0x0000018F (first four data bytes)
    private static final byte[] CAN_ID_MASK = {
            (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0
    };
    private static final byte[] CAN_ID_MATCH = {
            (byte) 0x00, (byte) 0x00, (byte) 0x01, (byte) 0x80
    };

    // SNIFF_MODE | CAN_ID_BOTH - passive 29-bit listening on OpenPort 2.0
    private static final int CONNECT_FLAGS = 0x10000800;

    private static final int CAN_BAUD = 500000;
    private static final long READ_TIMEOUT_MS = 100L;

    // PASSTHRU_MSG CAN layout: 4-byte ID + 8-byte payload
    private static final int CAN_ID_LEN = 4;
    private static final int AEM_MSG_LEN = 8;
    private static final int FRAME_LEN = CAN_ID_LEN + AEM_MSG_LEN;

    // Sensor state codes (low 5 bits of byte 7)
    private static final int STATE_RESET     = 0;
    private static final int STATE_WARM_UP   = 1;
    private static final int STATE_STABILIZE = 2;
    private static final int STATE_READ_PUMP = 3;
    private static final int STATE_EQUALIZE  = 4;
    private static final int STATE_READ_RCAL = 5;
    private static final int STATE_RUN       = 6;
    private static final int STATE_OVERHEAT  = 7;
    private static final int STATE_OVERCOOL  = 8;
    private static final int STATE_HEATER_SHORT = 9;
    private static final int STATE_HEATER_OPEN   = 10;
    private static final int STATE_START_FAC     = 11;
    private static final int STATE_FAC           = 12;
    private static final int STATE_DETECT_SENSOR = 13;
    private static final int STATE_READ_JUNCT    = 14;
    private static final int STATE_EVAP_STARTUP  = 15;
    private static final int STATE_SENSOR_TYPE   = 16;
    private static final int STATE_PREPARE_RUN   = 17;
    private static final int STATE_SENSOR_SAVE   = 18;
    private static final int STATE_NEED_FAC      = 19;
    private static final int STATE_ERROR         = 20;

    // Byte 6 status flags
    private static final int FLAG_BOSCH_LSU42  = (1 << 0);
    private static final int FLAG_BOSCH_LSU49  = (1 << 1);
    private static final int FLAG_NTK_LH       = (1 << 2);
    private static final int FLAG_NTK_LHA      = (1 << 3);
    private static final int FLAG_HEATER_PID   = (1 << 4);
    private static final int FLAG_FREE_AIR_CAL = (1 << 5);
    private static final int FLAG_FAC_REQUIRED = (1 << 6);
    private static final int FLAG_DATA_VALID   = (1 << 7);

    // Byte 7 high bits
    private static final int BIT_SENSOR_FAULT = (1 << 6);
    private static final int BIT_FATAL_ERROR  = (1 << 7);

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
            api = new J2534Impl(Protocol.CAN, libraryName);

            deviceId = api.open();
            if (deviceId < 0) {
                LOGGER.error("Failed to open J2534 device: " + libraryName);
                return;
            }
            LOGGER.info("J2534 device opened: " + libraryName + " (ID: " + deviceId + ")");

            Version ver = api.readVersion(deviceId);
            LOGGER.info("J2534 Version - Firmware: " + ver.firmware +
                    ", DLL: " + ver.dll + ", API: " + ver.api);

            channelId = api.connect(deviceId, CONNECT_FLAGS, CAN_BAUD);
            if (channelId < 0) {
                LOGGER.error("Failed to connect CAN channel");
                api.close(deviceId);
                deviceId = -1;
                return;
            }
            LOGGER.info("CAN channel connected (ID: " + channelId +
                    ", baud: " + CAN_BAUD + ", flags: 0x" +
                    Integer.toHexString(CONNECT_FLAGS) + ")");

            double vBatt = api.getVbattery(deviceId);
            LOGGER.info("Vehicle battery voltage: " + vBatt + "V");

            filterId = api.startPassMsgFilter(
                    channelId, CAN_ID_MASK, CAN_ID_MATCH, TxFlags.NO_FLAGS);
            if (filterId < 0) {
                LOGGER.error("Failed to set CAN pass filter");
                api.disconnect(channelId);
                channelId = -1;
                api.close(deviceId);
                deviceId = -1;
                return;
            }
            LOGGER.info("AEMnet pass filter set for IDs 0x" +
                    Integer.toHexString(AEM_CAN_ID_MIN) + " - 0x" +
                    Integer.toHexString(AEM_CAN_ID_MAX) +
                    " (filter ID: " + filterId + ")");

            LOGGER.info("Starting AEMnet CAN polling loop");
            int consecutiveTimeouts = 0;

            while (!stop) {
                byte[] response;
                try {
                    response = api.readMsg(channelId, 1, READ_TIMEOUT_MS);
                } catch (J2534Exception e) {
                    if (isTimeout(e)) {
                        // AEM broadcasts at 100 Hz; brief gaps are normal.
                        consecutiveTimeouts++;
                        if (consecutiveTimeouts == 1 || consecutiveTimeouts % 20 == 0) {
                            LOGGER.debug("No AEMnet messages for " +
                                    consecutiveTimeouts + " polls");
                        }
                    } else {
                        LOGGER.warn("J2534 read error: " + e.getMessage());
                    }
                    continue;
                } catch (Throwable t) {
                    LOGGER.error("Error reading CAN message", t);
                    continue;
                }

                if (response == null || response.length == 0) {
                    consecutiveTimeouts++;
                    continue;
                }
                consecutiveTimeouts = 0;
                parseAemMessage(response);
            }

            LOGGER.info("AEMnet CAN polling loop stopped");

        } catch (J2534Exception e) {
            LOGGER.error("J2534 initialization error: " + e.getMessage(), e);
        } catch (Throwable t) {
            LOGGER.error("Fatal error in AEM CAN runner", t);
        } finally {
            cleanup();
        }
    }

    private static boolean isTimeout(J2534Exception e) {
        String message = e.getMessage();
        return message != null && message.contains("timeout");
    }

    /**
     * Decode one PASSTHRU_MSG: four big-endian CAN ID bytes followed by the
     * eight AEMnet data bytes. Frames outside the X-Series UEGO ID range are
     * ignored, which also guards against mis-parsing unrelated CAN traffic.
     */
    private void parseAemMessage(byte[] msg) {
        if (msg == null || msg.length < FRAME_LEN) {
            LOGGER.trace("AEMnet frame too short: " +
                    (msg != null ? msg.length : 0) + " bytes");
            return;
        }

        int canId = ((msg[0] & 0xFF) << 24) | ((msg[1] & 0xFF) << 16) |
                    ((msg[2] & 0xFF) << 8) | (msg[3] & 0xFF);
        if (canId < AEM_CAN_ID_MIN || canId > AEM_CAN_ID_MAX) {
            LOGGER.trace("Ignoring non-AEM CAN frame 0x" +
                    Integer.toHexString(canId));
            return;
        }

        final int i = CAN_ID_LEN;

        // Bytes 0-1: Lambda, unsigned 16-bit, big-endian, 0.0001/bit
        int lambdaRaw = ((msg[i] & 0xFF) << 8) | (msg[i + 1] & 0xFF);
        double lambda = lambdaRaw * 0.0001;

        // Bytes 2-3: Oxygen, signed 16-bit, big-endian, 0.001 %/bit
        int oxygenRaw = (short) (((msg[i + 2] & 0xFF) << 8) |
                                 (msg[i + 3] & 0xFF));
        double oxygen = oxygenRaw * 0.001;

        // Bytes 4-5: system / heater voltage, 0.1 V/bit
        double systemVolts = (msg[i + 4] & 0xFF) * 0.1;
        double heaterVolts = (msg[i + 5] & 0xFF) * 0.1;

        int flags = msg[i + 6] & 0xFF;
        int stateByte = msg[i + 7] & 0xFF;
        int state = stateByte & 0x1F;
        boolean sensorFault = (stateByte & BIT_SENSOR_FAULT) != 0;
        boolean fatalError = (stateByte & BIT_FATAL_ERROR) != 0;

        for (AemCanDataItem item : dataItems) {
            item.setCanData(lambda, oxygen, systemVolts, heaterVolts,
                    state, flags);
        }

        if (LOGGER.isTraceEnabled()) {
            LOGGER.trace(String.format(
                    "AEMnet 0x%06X: %s [%s%s%s] lambda=%.4f O2=%.3f%% " +
                    "sysV=%.1f heatV=%.1f",
                    canId, getStateName(state), getFlagsDescription(flags),
                    sensorFault ? " SensorFault" : "",
                    fatalError ? " FatalError" : "",
                    lambda, oxygen, systemVolts, heaterVolts));
        }
    }

    /** Human-readable name for the 5-bit sensor state code. */
    static String getStateName(int state) {
        switch (state) {
            case STATE_RESET:         return "Reset";
            case STATE_WARM_UP:       return "Warm Up";
            case STATE_STABILIZE:     return "Stabilize";
            case STATE_READ_PUMP:     return "Read Nernst Pump";
            case STATE_EQUALIZE:      return "Equalize";
            case STATE_READ_RCAL:     return "Read Rcal";
            case STATE_RUN:           return "Run";
            case STATE_OVERHEAT:      return "Overheat";
            case STATE_OVERCOOL:      return "Overcool";
            case STATE_HEATER_SHORT:  return "Heater Short";
            case STATE_HEATER_OPEN:   return "Heater Open";
            case STATE_START_FAC:     return "Start FAC";
            case STATE_FAC:           return "FAC";
            case STATE_DETECT_SENSOR: return "Detect Sensor";
            case STATE_READ_JUNCT:    return "Read Junction Temp";
            case STATE_EVAP_STARTUP:  return "Evap Startup";
            case STATE_SENSOR_TYPE:   return "Sensor Type";
            case STATE_PREPARE_RUN:   return "Prepare to Run";
            case STATE_SENSOR_SAVE:   return "Sensor Save";
            case STATE_NEED_FAC:      return "Need FAC";
            case STATE_ERROR:         return "Error";
            default:                  return "Unknown(" + state + ")";
        }
    }

    /** Human-readable description of the AEMnet status bitmask. */
    static String getFlagsDescription(int flags) {
        StringBuilder sb = new StringBuilder();
        if ((flags & FLAG_DATA_VALID) != 0)   sb.append("DataValid ");
        if ((flags & FLAG_FAC_REQUIRED) != 0) sb.append("FACRequired ");
        if ((flags & FLAG_FREE_AIR_CAL) != 0) sb.append("FreeAirCal ");
        if ((flags & FLAG_HEATER_PID) != 0)   sb.append("HeaterPID ");
        if ((flags & FLAG_NTK_LHA) != 0)      sb.append("NTK-LHA ");
        if ((flags & FLAG_NTK_LH) != 0)       sb.append("NTK-L#H# ");
        if ((flags & FLAG_BOSCH_LSU49) != 0)  sb.append("Bosch-LSU4.9 ");
        if ((flags & FLAG_BOSCH_LSU42) != 0)  sb.append("Bosch-LSU4.2 ");
        return sb.length() > 0 ? sb.toString().trim() : "None";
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
                LOGGER.debug("CAN filter stopped");
            }
        } catch (Throwable t) {
            LOGGER.warn("Error stopping CAN filter", t);
        }

        try {
            if (channelId >= 0) {
                api.clearBuffers(channelId);
                api.disconnect(channelId);
                LOGGER.debug("CAN channel disconnected");
            }
        } catch (Throwable t) {
            LOGGER.warn("Error disconnecting CAN channel", t);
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
