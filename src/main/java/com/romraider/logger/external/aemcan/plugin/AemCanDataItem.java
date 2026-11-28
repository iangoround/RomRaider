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

package com.romraider.logger.external.aemcan.plugin;

import static com.romraider.logger.external.core.ExternalDataConvertorLoader.loadConvertors;

import com.romraider.logger.ecu.definition.EcuDataConvertor;
import com.romraider.logger.external.core.DataListener;
import com.romraider.logger.external.core.ExternalDataItem;
import com.romraider.logger.external.core.ExternalSensorConversions;

/**
 * One loggable channel of an AEM X-Series UEGO wideband on AEMnet.
 *
 * A single instance represents one channel; AemCanDataSource creates one
 * instance per channel at construction time so that the Logger can discover
 * them before a connection is made.
 */
public final class AemCanDataItem implements ExternalDataItem, DataListener {

    public enum Channel {
        LAMBDA       ("AEM UEGO Wideband [CAN]",   "AEM X-Series UEGO lambda (CAN bus)"),
        OXYGEN       ("AEM UEGO Oxygen [CAN]",     "AEM X-Series UEGO oxygen percentage (CAN bus)"),
        SYSTEM_VOLTS ("AEM UEGO System Volts [CAN]", "AEM X-Series UEGO supply voltage (CAN bus)"),
        HEATER_VOLTS ("AEM UEGO Heater Volts [CAN]", "AEM X-Series UEGO heater voltage (CAN bus)"),
        SENSOR_STATE ("AEM UEGO Sensor State [CAN]", "AEM X-Series UEGO sensor state code (CAN bus)"),
        STATE_FLAGS  ("AEM UEGO State Flags [CAN]",  "AEM X-Series UEGO state/validity bitmask (CAN bus)");

        private final String name;
        private final String description;

        Channel(String name, String description) {
            this.name = name;
            this.description = description;
        }

        public String getName() { return name; }

        public String getDescription() { return description; }
    }

    private final Channel channel;
    private EcuDataConvertor[] convertors;
    private double lambda;
    private double oxygen;
    private double systemVolts;
    private double heaterVolts;
    private double sensorState;
    private double stateFlags;

    public AemCanDataItem(Channel channel, ExternalSensorConversions... convertorList) {
        this.channel = channel;
        convertors = loadConvertors(this,
                new EcuDataConvertor[convertorList.length], convertorList);
    }

    public String getName() {
        return channel.getName();
    }

    public String getDescription() {
        return channel.getDescription();
    }

    public double getData() {
        switch (channel) {
            case LAMBDA:       return lambda;
            case OXYGEN:       return oxygen;
            case SYSTEM_VOLTS: return systemVolts;
            case HEATER_VOLTS: return heaterVolts;
            case SENSOR_STATE: return sensorState;
            case STATE_FLAGS:  return stateFlags;
            default:           return 0.0;
        }
    }

    public void setData(double data) {
        switch (channel) {
            case LAMBDA:       lambda = data;       break;
            case OXYGEN:       oxygen = data;       break;
            case SYSTEM_VOLTS: systemVolts = data;  break;
            case HEATER_VOLTS: heaterVolts = data;  break;
            case SENSOR_STATE: sensorState = data;  break;
            case STATE_FLAGS:  stateFlags = data;   break;
            default:                               break;
        }
    }

    public EcuDataConvertor[] getConvertors() {
        return convertors;
    }

    /** Update every channel from one decoded AEMnet frame. */
    public void setCanData(double lambda, double oxygen, double sysVolts,
                           double heaterVolts, int sensorState, int stateFlags) {
        this.lambda = lambda;
        this.oxygen = oxygen;
        this.systemVolts = sysVolts;
        this.heaterVolts = heaterVolts;
        this.sensorState = sensorState;
        this.stateFlags = stateFlags;
    }
}
