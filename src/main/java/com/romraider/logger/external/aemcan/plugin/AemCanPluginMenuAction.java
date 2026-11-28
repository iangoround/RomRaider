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

import static javax.swing.JOptionPane.QUESTION_MESSAGE;
import static javax.swing.JOptionPane.showInputDialog;

import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.romraider.io.j2534.api.J2534Library;
import com.romraider.io.j2534.api.J2534LibraryLocator;
import com.romraider.logger.ecu.EcuLogger;
import com.romraider.swing.menubar.action.AbstractAction;

/**
 * Plugin menu action for selecting the J2534 library. A J2534/CAN device has
 * no serial port, so the generic "select COM port" dialog is not applicable.
 */
public final class AemCanPluginMenuAction extends AbstractAction {
    private static final String TITLE = "AEM UEGO Wideband [CAN / J2534]";

    private final AemCanDataSource dataSource;

    public AemCanPluginMenuAction(EcuLogger logger, AemCanDataSource dataSource) {
        super(logger);
        this.dataSource = dataSource;
    }

    public void actionPerformed(ActionEvent actionEvent) {
        List<LibraryChoice> choices = new ArrayList<LibraryChoice>();
        choices.add(new LibraryChoice("Auto (registry / default)", null));
        try {
            Set<J2534Library> libraries = J2534LibraryLocator.getLibraries("CAN");
            if (libraries != null) {
                for (J2534Library library : libraries) {
                    String path = library.getLibrary();
                    if (path != null && !path.isEmpty()) {
                        choices.add(new LibraryChoice(
                                library.getVendor() + " - " + path, path));
                    }
                }
            }
        } catch (Throwable t) {
            showInputDialog(logger,
                    "J2534 library discovery failed: " + t.getMessage(),
                    TITLE, QUESTION_MESSAGE);
        }

        Object selected = showInputDialog(logger,
                "Select the J2534 library for the AEM wideband:",
                TITLE, QUESTION_MESSAGE, null,
                choices.toArray(), choices.get(0));
        if (selected instanceof LibraryChoice) {
            dataSource.setJ2534Library(((LibraryChoice) selected).path);
        }
    }

    private static final class LibraryChoice {
        private final String label;
        private final String path;

        LibraryChoice(String label, String path) {
            this.label = label;
            this.path = path;
        }

        @Override
        public String toString() {
            return label;
        }
    }
}
