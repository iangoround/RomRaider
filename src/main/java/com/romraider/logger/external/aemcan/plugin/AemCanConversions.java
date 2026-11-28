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

import com.romraider.logger.ecu.ui.handler.dash.GaugeMinMax;
import com.romraider.logger.external.core.ExternalSensorConversions;

/**
 * Pass-through conversions for the non-Lambda AEMnet fields. The value
 * produced by the runner is already in engineering units, so the expression
 * is the identity function.
 */
public enum AemCanConversions implements ExternalSensorConversions {
    OXYGEN      ("O2 %",  "x", "0.000", new GaugeMinMax(-33.0, 33.0, 1.0)),
    VOLTS       ("V",     "x", "0.0",   new GaugeMinMax(0.0, 25.5, 0.5)),
    STATE       ("state", "x", "0",     new GaugeMinMax(0.0, 20.0, 1.0)),
    FLAGS       ("bits",  "x", "0",     new GaugeMinMax(0.0, 255.0, 16.0));

    private final String units;
    private final String expression;
    private final String format;
    private final GaugeMinMax gaugeMinMax;

    AemCanConversions(String units, String expression, String format,
                      GaugeMinMax gaugeMinMax) {
        this.units = units;
        this.expression = expression;
        this.format = format;
        this.gaugeMinMax = gaugeMinMax;
    }

    public String units() { return units; }

    public String expression() { return expression; }

    public String format() { return format; }

    public GaugeMinMax gaugeMinMax() { return gaugeMinMax; }
}
