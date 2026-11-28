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

import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_146;
import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_147;
import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_155;
import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_172;
import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_34;
import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_64;
import static com.romraider.logger.external.core.SensorConversionsLambda.AFR_90;
import static com.romraider.logger.external.core.SensorConversionsLambda.LAMBDA;
import static com.romraider.util.ThreadUtil.runAsDaemon;
import static java.util.Arrays.asList;

import java.util.List;
import java.util.Properties;

import javax.swing.Action;

import com.romraider.logger.ecu.EcuLogger;
import com.romraider.logger.external.aemcan.io.AemCanRunner;
import com.romraider.logger.external.core.ExternalDataItem;
import com.romraider.logger.external.core.ExternalDataSource;

/**
 * AEM X-Series UEGO Wideband CAN bus plugin.
 *
 * Reads AEMnet CAN bus messages (CAN ID 0x000A0000) from an AEM wideband
 * controller via a J2534 pass-through device (e.g. Tactrix OpenPort 2.0)
 * connected to the vehicle CAN bus.
 *
 * Data reported per AEMnet CAN protocol spec:
 *   - Lambda (16-bit, 0.0001 Lambda/bit, range 0-6.5535)
 *   - AFR (16-bit, 0.001465 AFR/bit, range 0-96.0088)
 *   - System Volts (8-bit, 0.1 V/bit)
 *   - Heater Volts (8-bit, 0.1 V/bit)
 *   - Sensor State (8-bit, 0=Reset..20=Error)
 *   - Sensor State Flags (8-bit bitmask)
 */
public final class AemCanDataSource implements ExternalDataSource {

    private static final String DEFAULT_LIB = "libop20pt32";

    private AemCanDataItem dataItem;
    private AemCanRunner runner;
    private String port;
    private String j2534Library;

    public String getId() {
        return getClass().getName();
    }

    public String getName() {
        return "AEM UEGO Wideband [CAN / J2534]";
    }

    public String getVersion() {
        return "1.0.0";
    }

    public List<? extends ExternalDataItem> getDataItems() {
        return asList(dataItem);
    }

    public Action getMenuAction(EcuLogger logger) {
        return null;
    }

    public void setPort(String port) {
        this.port = port;
    }

    public String getPort() {
        return port;
    }

    public void setProperties(Properties properties) {
        String lib = properties.getProperty("datasource.j2534library");
        j2534Library = (lib != null && !lib.isEmpty()) ? lib : DEFAULT_LIB;
    }

    public void connect() {
        dataItem = new AemCanDataItem(
                LAMBDA, AFR_147, AFR_90, AFR_146,
                AFR_64, AFR_155, AFR_172, AFR_34);
        runner = new AemCanRunner(dataItem, j2534Library);
        runAsDaemon(runner);
    }

    public void disconnect() {
        if (runner != null) {
            runner.stop();
            runner = null;
        }
    }
}
