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
import static com.romraider.util.Platform.WINDOWS;
import static com.romraider.util.Platform.isPlatform;
import static com.romraider.util.ThreadUtil.runAsDaemon;
import static java.util.Arrays.asList;

import java.util.List;
import java.util.Properties;
import java.util.Set;

import javax.swing.Action;

import org.apache.log4j.Logger;
import static org.apache.log4j.Logger.getLogger;

import com.romraider.io.j2534.api.J2534Library;
import com.romraider.io.j2534.api.J2534LibraryLocator;
import com.romraider.logger.ecu.EcuLogger;
import com.romraider.logger.external.aemcan.io.AemCanRunner;
import com.romraider.logger.external.aemcan.plugin.AemCanDataItem.Channel;
import com.romraider.logger.external.core.ExternalDataItem;
import com.romraider.logger.external.core.ExternalDataSource;

/**
 * AEM X-Series UEGO Wideband AEMnet (CAN / J2534) data source.
 *
 * On Windows the J2534 library is discovered from the PassThruSupport.04.04
 * registry via {@link J2534LibraryLocator}. It can be overridden with the
 * plugin property {@code datasource.j2534library} or from the plugin menu.
 */
public final class AemCanDataSource implements ExternalDataSource {
    private static final Logger LOGGER = getLogger(AemCanDataSource.class);

    private static final String DEFAULT_LIB = "op20pt32";
    private static final String PROP_LIBRARY = "datasource.j2534library";
    private static final String PROTOCOL_CAN = "CAN";

    private final List<AemCanDataItem> dataItems;
    private AemCanRunner runner;
    private String port;
    private String j2534Library;

    public AemCanDataSource() {
        // Data items must exist before the Logger calls getDataItems().
        dataItems = asList(
                new AemCanDataItem(Channel.LAMBDA,
                        LAMBDA, AFR_147, AFR_90, AFR_146,
                        AFR_64, AFR_155, AFR_172, AFR_34),
                new AemCanDataItem(Channel.OXYGEN, AemCanConversions.OXYGEN),
                new AemCanDataItem(Channel.SYSTEM_VOLTS, AemCanConversions.VOLTS),
                new AemCanDataItem(Channel.HEATER_VOLTS, AemCanConversions.VOLTS),
                new AemCanDataItem(Channel.SENSOR_STATE, AemCanConversions.STATE),
                new AemCanDataItem(Channel.STATE_FLAGS, AemCanConversions.FLAGS));
    }

    public String getId() {
        return getClass().getName();
    }

    public String getName() {
        return "AEM UEGO Wideband [CAN / J2534]";
    }

    public String getVersion() {
        return "1.0.1";
    }

    public List<? extends ExternalDataItem> getDataItems() {
        return dataItems;
    }

    public Action getMenuAction(EcuLogger logger) {
        return new AemCanPluginMenuAction(logger, this);
    }

    public void setPort(String port) {
        this.port = port;
    }

    public String getPort() {
        return port;
    }

    public void setProperties(Properties properties) {
        String lib = properties.getProperty(PROP_LIBRARY);
        if (lib != null && !lib.trim().isEmpty()) {
            j2534Library = lib.trim();
        }
    }

    /** Explicit library override selected from the plugin menu. */
    public void setJ2534Library(String library) {
        if (library == null || library.trim().isEmpty()) {
            j2534Library = null;
        } else {
            j2534Library = library.trim();
        }
    }

    public String getJ2534Library() {
        return j2534Library;
    }

    private String resolveLibrary() {
        if (j2534Library != null && !j2534Library.isEmpty()) {
            return j2534Library;
        }
        if (isPlatform(WINDOWS)) {
            try {
                Set<J2534Library> libraries =
                        J2534LibraryLocator.getLibraries(PROTOCOL_CAN);
                if (libraries != null) {
                    for (J2534Library library : libraries) {
                        String path = library.getLibrary();
                        if (path != null && !path.isEmpty()) {
                            LOGGER.info("Using J2534 library: " + path +
                                    " (" + library.getVendor() + ")");
                            return path;
                        }
                    }
                }
            } catch (Throwable t) {
                LOGGER.warn("J2534 library discovery failed: " + t.getMessage());
            }
        }
        LOGGER.info("Using default J2534 library: " + DEFAULT_LIB);
        return DEFAULT_LIB;
    }

    public void connect() {
        if (runner != null) return;
        runner = new AemCanRunner(dataItems, resolveLibrary());
        runAsDaemon(runner);
    }

    public void disconnect() {
        if (runner != null) {
            runner.stop();
            runner = null;
        }
    }
}
