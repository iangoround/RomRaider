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
 * Data item for AEM X-Series UEGO wideband sensor over CAN.
 *
 * Holds the Lambda value (primary reading from AEMnet CAN message)
 * and provides sensor state information.
 */
public final class AemCanDataItem implements ExternalDataItem, DataListener {
    private EcuDataConvertor[] convertors;
    private double data;
    private double systemVolts;
    private double heaterVolts;
    private int sensorState;
    private int sensorStateFlags;

    public AemCanDataItem(ExternalSensorConversions... convertorList) {
        super();
        convertors = new EcuDataConvertor[convertorList.length];
        convertors = loadConvertors(this, convertors, convertorList);
    }

    public String getName() {
        return "AEM UEGO Wideband [CAN]";
    }

    public String getDescription() {
        return "AEM X-Series UEGO Wideband data (CAN bus)";
    }

    public double getData() {
        return data;
    }

    public void setData(double data) {
        this.data = data;
    }

    public EcuDataConvertor[] getConvertors() {
        return convertors;
    }

    /**
     * Update from a parsed CAN message.
     */
    public void setCanData(double lambda, double afr,
                           double sysVolts, double heaterVolts,
                           int sensorState, int sensorStateFlags) {
        this.data = lambda;
        this.systemVolts = sysVolts;
        this.heaterVolts = heaterVolts;
        this.sensorState = sensorState;
        this.sensorStateFlags = sensorStateFlags;
    }

    /**
     * @return System supply voltage in volts (0-25.5V)
     */
    public double getSystemVolts() {
        return systemVolts;
    }

    /**
     * @return Heater drive voltage in volts (0-25.5V)
     */
    public double getHeaterVolts() {
        return heaterVolts;
    }

    /**
     * @return Sensor state code (0=Reset, 1=Warm Up, 6=Run, 20=Error, etc.)
     */
    public int getSensorState() {
        return sensorState;
    }

    /**
     * @return Sensor state flags bitmask
     */
    public int getSensorStateFlags() {
        return sensorStateFlags;
    }
}
