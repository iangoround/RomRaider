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
 * CAN bus runner for AEM X-Series UEGO wideband sensor via J2534.
 *
 * Connects to a J2534 pass-through device (Tactrix OpenPort 2.0 on Windows),
 * listens on CAN channel for AEMnet messages (CAN ID 0x000A0000),
 * and parses the AEM wideband data (Lambda, AFR, voltage, state).
 *
 * AEMnet CAN Protocol (from AEM documentation):
 *   Message ID: 0x000A0000, 50ms continuous (20Hz)
 *   Bytes 0-1: Lambda  (16-bit unsigned, 0.0001 Lambda/bit)
 *   Bytes 2-3: AFR     (16-bit unsigned, 0.001465 AFR/bit)
 *   Byte 4:  System Volts  (8-bit unsigned, 0.1 V/bit)
 *   Byte 5:  Heater Volts  (8-bit unsigned, 0.1 V/bit)
 *   Byte 6:  Sensor State Flags (bitmask)
 *   Byte 7:  Sensor State (0=Reset..20=Error)
 *
 * J2534 Library:
 *   Windows: op20pt32 (Tactrix OpenPort 2.0, registered in registry)
 *   Linux:   libop20pt32 (via openport-j2534 or similar)
 *   Configurable via plugin property: datasource.j2534library
 */
public final class AemCanRunner implements Stoppable {
    private static final Logger LOGGER = getLogger(AemCanRunner.class);

    // AEM X-Series UEGO CAN ID (AEMnet protocol)
    private static final int AEM_CAN_ID = 0x000A0000;

    // CAN ID in J2534 big-endian 4-byte format
    // 0x000A0000 -> [0x00, 0x00, 0x0A, 0x00]
    private static final byte[] CAN_ID_MATCH = {
            (byte) 0x00, (byte) 0x00, (byte) 0x0A, (byte) 0x00
    };
    private static final byte[] CAN_ID_MASK = {
            (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
    };

    // J2534 CAN baud rate (500 kbps standard OBD-II CAN)
    private static final int CAN_BAUD = 500000;

    // Polling timeout (AEM sends at 20Hz = 50ms interval)
    private static final long READ_TIMEOUT_MS = 100L;

    // AEMnet message data length
    private static final int AEM_MSG_LEN = 8;

    // J2534 PASSTHRU_MSG header size (C struct, platform-independent layout)
    //  CAN ID:     4 bytes (bytes 0-3)
    //  RxStatus:   1 byte  (byte 4)
    //  ProtocolID: 1 byte  (byte 5)
    //  DataLen:    2 bytes (bytes 6-7)
    //  Timestamp:  4 bytes (bytes 8-11)
    //  Reserved:   4 bytes (bytes 12-15)
    //  Data:       starts at byte 16
    private static final int PASSTHRU_MSG_HEADER = 16;

    // Minimum expected message size with header (8 bytes data + 16 header)
    private static final int MIN_MSG_SIZE = PASSTHRU_MSG_HEADER + AEM_MSG_LEN;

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

    // Sensor state flag bits (byte 6 bitmask)
    private static final int FLAG_BOSCH_LSU42 = (1 << 0);
    private static final int FLAG_BOSCH_LSU49 = (1 << 1);
    private static final int FLAG_NTK_LH      = (1 << 2);
    private static final int FLAG_NTK_LHA     = (1 << 3);
    private static final int FLAG_HEATER_PID  = (1 << 4);
    private static final int FLAG_FREE_AIR_CAL = (1 << 5);
    private static final int FLAG_FAC_REQUIRED = (1 << 6);
    private static final int FLAG_DATA_VALID  = (1 << 7);

    private J2534 api;
    private final AemCanDataItem dataItem;
    private final String libraryName;
    private final boolean isWindows;
    private boolean stop;

    // J2534 handles
    private int deviceId = -1;
    private int channelId = -1;
    private int filterId = -1;

    /**
     * Create a new AEM CAN runner.
     *
     * @param dataItem    Data item to update with parsed values
     * @param libraryName J2534 library name
     *                    (Windows: "op20pt32", Linux: "libop20pt32")
     */
    public AemCanRunner(AemCanDataItem dataItem, String libraryName) {
        this.dataItem = dataItem;
        this.libraryName = (libraryName != null && !libraryName.isEmpty())
                ? libraryName : "op20pt32";  // Windows default
        this.isWindows = System.getProperty("os.name").startsWith("Windows");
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
                    Integer.toHexString(AEM_CAN_ID) +
                    " (filter ID: " + filterId + ")");

            // Main read loop
            LOGGER.info("Starting AEM CAN data polling loop");
            int consecutiveTimeouts = 0;
            final int maxConsecutiveTimeouts = 20;  // ~2 seconds at 100ms

            while (!stop) {
                try {
                    byte[] response = api.readMsg(channelId,
                            1, READ_TIMEOUT_MS);

                    if (response == null || response.length == 0) {
                        // No message received (timeout)
                        consecutiveTimeouts++;
                        if (consecutiveTimeouts > maxConsecutiveTimeouts) {
                            LOGGER.warn("No AEM messages for " +
                                    consecutiveTimeouts + " polls " +
                                    "(" + (consecutiveTimeouts / 10) +
                                    "s)");
                        }
                        continue;
                    }

                    consecutiveTimeouts = 0;

                    // Parse AEMnet protocol data
                    parseAemMessage(response);

                } catch (J2534Exception e) {
                    LOGGER.warn("J2534 read error: " + e.getMessage());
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
     * The J2534 readMsg(channelId, numMsg, timeout) returns the raw
     * PASSTHRU_MSG structure:
     *   Bytes 0-3:   CAN ID (big-endian)
     *   Byte 4:      RxStatus flags
     *   Byte 5:      ProtocolID
     *   Bytes 6-7:   DataLength
     *   Bytes 8-11:  Timestamp
     *   Bytes 12-15: Reserved
     *   Byte 16+:    Data payload
     *
     * @param msg Raw PASSTHRU_MSG from J2534 readMsg
     */
    private void parseAemMessage(byte[] msg) {
        if (msg == null || msg.length == 0) {
            return;
        }

        // Extract data payload from PASSTHRU_MSG structure
        byte[] dataBytes = extractDataBytes(msg);
        if (dataBytes == null || dataBytes.length < AEM_MSG_LEN) {
            LOGGER.trace("AEM CAN message too short: " +
                    (dataBytes != null ? dataBytes.length : 0) +
                    " bytes (expected " + AEM_MSG_LEN + ")");
            return;
        }

        try {
            // Bytes 0-1: Lambda (16-bit unsigned, big-endian)
            // Scaling: 0.0001 Lambda/bit, range 0 - 6.5535
            int lambdaRaw = ((dataBytes[0] & 0xFF) << 8) |
                            (dataBytes[1] & 0xFF);
            double lambda = lambdaRaw * 0.0001;

            // Bytes 2-3: AFR (16-bit unsigned, big-endian)
            // Scaling: 0.001465 AFR/bit, range 0 - 96.0088
            int afrRaw = ((dataBytes[2] & 0xFF) << 8) |
                         (dataBytes[3] & 0xFF);
            double afr = afrRaw * 0.001465;

            // Byte 4: System Volts (8-bit unsigned)
            // Scaling: 0.1 V/bit, range 0 - 25.5V
            double systemVolts = (dataBytes[4] & 0xFF) * 0.1;

            // Byte 5: Heater Volts (8-bit unsigned)
            // Scaling: 0.1 V/bit, range 0 - 25.5V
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
     * Handles both full PASSTHRU_MSG structure (16-byte header + data)
     * and raw data-only messages (for compatibility with different
     * RomRaider J2534 configurations).
     *
     * @param msg Raw message from J2534 readMsg
     * @return Data payload bytes, or null if message is too short
     */
    private byte[] extractDataBytes(byte[] msg) {
        // If message is exactly 8 bytes, it's data-only (no header)
        if (msg.length == AEM_MSG_LEN) {
            return msg;
        }

        // If message has the full PASSTHRU_MSG header (16 bytes)
        // Data starts at byte 16
        if (msg.length >= MIN_MSG_SIZE) {
            int dataLen = Math.min(msg.length - PASSTHRU_MSG_HEADER,
                    AEM_MSG_LEN);
            byte[] data = new byte[dataLen];
            System.arraycopy(msg, PASSTHRU_MSG_HEADER,
                    data, 0, dataLen);
            return data;
        }

        // Message is between 8 and 16 bytes - could be partial header
        // or truncated message. Return what we have.
        return msg;
    }

    /**
     * Get a human-readable name for the sensor state code.
     */
    static String getStateName(int state) {
        switch (state) {
            case STATE_RESET:      return "Reset";
            case STATE_WARM_UP:    return "Warm Up";
            case STATE_STABILIZE:  return "Stabilize";
            case STATE_READ_PUMP:  return "Read Nernst Pump";
            case STATE_EQUALIZE:   return "Equalize";
            case STATE_READ_RCAL:  return "Read Rcal";
            case STATE_RUN:        return "Run";
            case STATE_OVERHEAT:   return "Overheat";
            case STATE_OVERCOOL:   return "Overcool";
            case STATE_HEATER_SHORT: return "Heater Short";
            case STATE_HEATER_OPEN:  return "Heater Open";
            case STATE_START_FAC:  return "Start FAC";
            case STATE_FAC:        return "FAC";
            case STATE_DETECT_SENSOR: return "Detect Sensor";
            case STATE_READ_JUNCT:   return "Read Junction Temp";
            case STATE_EVAP_STARTUP: return "Evap Startup";
            case STATE_SENSOR_TYPE:  return "Sensor Type";
            case STATE_PREPARE_RUN:  return "Prepare to Run";
            case STATE_SENSOR_SAVE:  return "Sensor Save";
            case STATE_NEED_FAC:     return "Need FAC";
            case STATE_ERROR:        return "Error";
            default:                 return "Unknown(" + state + ")";
        }
    }

    /**
     * Get a human-readable description of the sensor state flags.
     */
    static String getFlagsDescription(int flags) {
        StringBuilder sb = new StringBuilder();
        if ((flags & FLAG_DATA_VALID) != 0) {
            sb.append("DataValid ");
        }
        if ((flags & FLAG_FAC_REQUIRED) != 0) {
            sb.append("FACRequired ");
        }
        if ((flags & FLAG_FREE_AIR_CAL) != 0) {
            sb.append("FreeAirCal ");
        }
        if ((flags & FLAG_HEATER_PID) != 0) {
            sb.append("HeaterPID ");
        }
        if ((flags & FLAG_NTK_LHA) != 0) {
            sb.append("NTK-LHA ");
        }
        if ((flags & FLAG_NTK_LH) != 0) {
            sb.append("NTK-L#H# ");
        }
        if ((flags & FLAG_BOSCH_LSU49) != 0) {
            sb.append("Bosch-LSU4.9 ");
        }
        if ((flags & FLAG_BOSCH_LSU42) != 0) {
            sb.append("Bosch-LSU4.2 ");
        }
        return sb.length() > 0 ? sb.toString().trim() : "None";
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
