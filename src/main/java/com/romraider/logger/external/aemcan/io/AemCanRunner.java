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
 * CAN bus runner for AEM X-Series UEGO wideband sensor.
 *
 * Connects to a J2534 pass-through device (e.g. Tactrix OpenPort 2.0),
 * listens on CAN channel for AEMnet messages (CAN ID 0x000A0000),
 * and parses the AEM wideband data (Lambda, AFR, voltage, state).
 *
 * AEMnet CAN Protocol (from AEM documentation):
 *   Message ID: 0x000A0000, 50ms continuous (20Hz)
 *   Bytes 0-1: Lambda  (16-bit unsigned, 0.0001 Lambda/bit, range 0-6.5535)
 *   Bytes 2-3: AFR     (16-bit unsigned, 0.001465 AFR/bit, range 0-96.0088)
 *   Byte 4:  System Volts  (8-bit unsigned, 0.1 V/bit, range 0-25.5V)
 *   Byte 5:  Heater Volts  (8-bit unsigned, 0.1 V/bit, range 0-25.5V)
 *   Byte 6:  Sensor State Flags (bitmask)
 *   Byte 7:  Sensor State (0=Reset, 1=Warm Up, 6=Run, 20=Error, etc.)
 *
 * The J2534 library name is configurable via the plugin properties file:
 *   datasource.j2534library=libop20pt32   (Linux default)
 *   datasource.j2534library=op20pt32      (Windows DLL, without .dll)
 */
public final class AemCanRunner implements Stoppable {
    private static final Logger LOGGER = getLogger(AemCanRunner.class);

    // AEM X-Series UEGO CAN ID (AEMnet protocol)
    private static final int AEM_CAN_ID = 0x000A0000;

    // CAN ID byte order in J2534: big-endian 4-byte array
    // ID 0x000A0000 -> bytes [0x00, 0x00, 0x0A, 0x00]
    private static final byte[] CAN_ID_MATCH = {
            (byte) 0x00, (byte) 0x00, (byte) 0x0A, (byte) 0x00
    };
    private static final byte[] CAN_ID_MASK = {
            (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
    };

    // J2534 CAN baud rate (500 kbps standard for most vehicles)
    private static final int CAN_BAUD = 500000;

    // Polling timeout in milliseconds (AEM sends at 20Hz = 50ms interval)
    private static final long READ_TIMEOUT_MS = 100L;

    // Number of messages to read per poll (batch for efficiency)
    private static final int MESSAGES_PER_READ = 1;

    // AEMnet message data length
    private static final int AEM_MSG_LEN = 8;

    // Sensor state codes from AEM documentation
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

    private J2534 api;
    private final AemCanDataItem dataItem;
    private final String libraryName;
    private boolean stop;

    // J2534 handles
    private int deviceId = -1;
    private int channelId = -1;
    private int filterId = -1;

    /**
     * Create a new AEM CAN runner.
     *
     * @param dataItem   Data item to update with parsed values
     * @param libraryName J2534 library name (e.g. "libop20pt32" on Linux,
     *                    "op20pt32" on Windows)
     */
    public AemCanRunner(AemCanDataItem dataItem, String libraryName) {
        this.dataItem = dataItem;
        this.libraryName = (libraryName != null) ? libraryName : "libop20pt32";
        this.api = null; // initialized in run()
    }

    @Override
    public void run() {
        try {
            // Initialize J2534 API
            api = new J2534Impl(Protocol.CAN, libraryName);

            // Open the J2534 device
            deviceId = api.open();
            if (deviceId < 0) {
                LOGGER.error("Failed to open J2534 device: " + libraryName);
                return;
            }
            LOGGER.info("J2534 device opened (ID: " + deviceId + ")");

            // Read device version info
            Version ver = api.readVersion(deviceId);
            LOGGER.info("J2534 Version - Firmware: " + ver.firmware +
                    ", DLL: " + ver.dll + ", API: " + ver.api);

            // Connect CAN channel at 500kbps
            channelId = api.connect(deviceId, 0, CAN_BAUD);
            if (channelId < 0) {
                LOGGER.error("Failed to connect CAN channel");
                api.close(deviceId);
                return;
            }
            LOGGER.info("CAN channel connected (ID: " + channelId +
                    ", baud: " + CAN_BAUD + ")");

            // Get battery voltage from pin 16
            double vBatt = api.getVbattery(deviceId);
            LOGGER.info("Vehicle battery voltage: " + vBatt + "V");

            // Set up pass message filter for AEM CAN ID 0x000A0000
            // This filter accepts only messages matching the AEM wideband ID
            filterId = api.startPassMsgFilter(
                    channelId, CAN_ID_MASK, CAN_ID_MATCH,
                    TxFlags.NO_FLAGS);
            if (filterId < 0) {
                LOGGER.error("Failed to set CAN pass filter");
                api.disconnect(channelId);
                api.close(deviceId);
                return;
            }
            LOGGER.info("CAN pass filter set for ID 0x" +
                    Integer.toHexString(AEM_CAN_ID) + " (filter ID: " + filterId + ")");

            // Main read loop
            LOGGER.info("Starting AEM CAN data polling loop");
            int consecutiveErrors = 0;
            final int maxConsecutiveErrors = 10;

            while (!stop) {
                try {
                    byte[] response = api.readMsg(channelId,
                            MESSAGES_PER_READ, READ_TIMEOUT_MS);

                    if (response == null || response.length == 0) {
                        // No message received (timeout)
                        consecutiveErrors++;
                        if (consecutiveErrors > maxConsecutiveErrors) {
                            LOGGER.warn("No AEM messages for " +
                                    consecutiveErrors + " polls");
                        }
                        continue;
                    }

                    consecutiveErrors = 0;

                    // Parse AEMnet protocol data
                    parseAemMessage(response);

                } catch (J2534Exception e) {
                    LOGGER.warn("J2534 read error: " + e.getMessage());
                    // Don't count J2534 errors as consecutive data errors
                } catch (Throwable t) {
                    LOGGER.error("Error reading CAN message", t);
                }
            }

            LOGGER.info("AEM CAN polling loop stopped");

        } catch (J2534Exception e) {
            LOGGER.error("J2534 initialization error: " + e.getMessage(), e);
        } catch (Throwable t) {
            LOGGER.error("Fatal error in AEM CAN runner", t);
        } finally {
            cleanup();
        }
    }

    /**
     * Parse an AEMnet CAN message and update the data item.
     *
     * @param msg Raw CAN message bytes (from J2534 readMsg)
     */
    private void parseAemMessage(byte[] msg) {
        if (msg == null || msg.length < AEM_MSG_LEN) {
            LOGGER.trace("AEM CAN message too short: " +
                    (msg != null ? msg.length : 0) + " bytes");
            return;
        }

        // Extract data bytes from the message
        // The J2534 PASSTHRU_MSG structure includes header bytes.
        // We need to find the actual data payload.
        byte[] dataBytes = extractDataBytes(msg);
        if (dataBytes == null || dataBytes.length < AEM_MSG_LEN) {
            LOGGER.trace("AEM CAN data payload too short: " +
                    (dataBytes != null ? dataBytes.length : 0) + " bytes");
            // Still update with partial data if possible
            dataBytes = msg;
        }

        try {
            // Bytes 0-1: Lambda (16-bit unsigned, big-endian)
            int lambdaRaw = ((dataBytes[0] & 0xFF) << 8) |
                            (dataBytes[1] & 0xFF);
            double lambda = lambdaRaw * 0.0001;

            // Bytes 2-3: AFR (16-bit unsigned, big-endian)
            int afrRaw = ((dataBytes[2] & 0xFF) << 8) |
                         (dataBytes[3] & 0xFF);
            double afr = afrRaw * 0.001465;

            // Byte 4: System Volts (8-bit unsigned)
            double systemVolts = (dataBytes[4] & 0xFF) * 0.1;

            // Byte 5: Heater Volts (8-bit unsigned)
            double heaterVolts = (dataBytes[5] & 0xFF) * 0.1;

            // Byte 6: Sensor State Flags (bitmask)
            int stateFlags = dataBytes[6] & 0xFF;

            // Byte 7: Sensor State (0-20)
            int state = dataBytes[7] & 0xFF;

            // Update data item
            dataItem.setCanData(lambda, afr, systemVolts,
                    heaterVolts, state, stateFlags);

            if (LOGGER.isTraceEnabled()) {
                LOGGER.trace(String.format(
                        "AEM CAN: Lambda=%.4f AFR=%.2f " +
                        "SysV=%.1f HeatV=%.1f State=%d Flags=0x%02X",
                        lambda, afr, systemVolts, heaterVolts,
                        state, stateFlags));
            }

        } catch (Exception e) {
            LOGGER.warn("Error parsing AEM CAN message", e);
        }
    }

    /**
     * Extract the data payload from a J2534 PASSTHRU_MSG response.
     *
     * The J2534 readMsg returns the raw PASSTHRU_MSG structure which
     * includes:
     *   - 4-byte CAN ID (bytes 0-3)
     *   - 1-byte RxStatus (byte 4)
     *   - 1-byte ProtocolID (byte 5)
     *   - 2-byte DataLength (bytes 6-7)
     *   - 4-byte Timestamp (bytes 8-11)
     *   - 4-byte Reserved (bytes 12-15)
     *   - Data payload starts at byte 16
     *
     * However, RomRaider's J2534 implementation may return just the
     * data bytes. This method handles both formats.
     *
     * @param msg Raw message from J2534 readMsg
     * @return Data payload bytes, or the original message if no header
     */
    private byte[] extractDataBytes(byte[] msg) {
        // If the message is exactly 8 bytes, it's likely just the data
        if (msg.length == AEM_MSG_LEN) {
            return msg;
        }

        // If the message is 16+ bytes, it includes the J2534 header
        // Data starts at byte 16 in the PASSTHRU_MSG structure
        if (msg.length >= 16) {
            int dataLen = Math.min(msg.length - 16, AEM_MSG_LEN);
            byte[] data = new byte[dataLen];
            System.arraycopy(msg, 16, data, 0, dataLen);
            return data;
        }

        // Otherwise, assume the message is just the data payload
        return msg;
    }

    @Override
    public void stop() {
        stop = true;
    }

    /**
     * Clean up J2534 resources.
     */
    private void cleanup() {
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
