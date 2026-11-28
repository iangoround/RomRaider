# AEM X-Series UEGO Wideband CAN Bus Plugin for RomRaider

## Overview

This plugin enables RomRaider Logger to read AEM X-Series UEGO wideband oxygen sensor data over CAN bus via a J2534 pass-through device (Tactrix OpenPort 2.0).

## Hardware Requirements

- **AEM X-Series UEGO Wideband** (30-0300, 30-0310, 30-0333, 30-0334, etc.)
- **Tactrix OpenPort 2.0** J2534 interface
- Vehicle with active CAN bus (OBD-II port connected)

## Wiring

Connect the AEM wideband controller to the vehicle CAN bus using the AEMnet CAN output:

```
AEM Wideband CAN-H  ->  Vehicle CAN-H (OBD-II pin 6)
AEM Wideband CAN-L  ->  Vehicle CAN-L (OBD-II pin 14)
AEM Wideband +12V   ->  Vehicle +12V (OBD-II pin 16)
AEM Wideband GND    ->  Vehicle GND (OBD-II pin 4/5)
```

The AEM X-Series outputs CAN data on ID `0x000A0000` at 20 Hz (50ms interval).

## Supported Data

| Parameter | Raw Type | Scaling | Range |
|-----------|----------|---------|-------|
| Lambda | 16-bit unsigned | 0.0001 Lambda/bit | 0.0000 - 6.5535 |
| AFR | 16-bit unsigned | 0.001465 AFR/bit | 0.00 - 96.01 |
| System Volts | 8-bit unsigned | 0.1 V/bit | 0.0 - 25.5V |
| Heater Volts | 8-bit unsigned | 0.1 V/bit | 0.0 - 25.5V |
| Sensor State | 8-bit | Code 0-20 | See state table below |
| Sensor Flags | 8-bit bitmask | Bitmask | See flag table below |

### Sensor State Codes

| Code | State |
|------|-------|
| 0 | Reset |
| 1 | Warm Up |
| 2 | Stabilize |
| 3 | Read Nernst Pump |
| 4 | Equalize |
| 5 | Read Rcal |
| 6 | Run (normal operation) |
| 7 | Overheat |
| 8 | Overcool |
| 9 | Heater Short |
| 10 | Heater Open |
| 11 | Start FAC |
| 12 | FAC (Free Air Calibration) |
| 13 | Detect Sensor |
| 14 | Read Junction Temp |
| 15 | Evap Startup |
| 16 | Sensor Type |
| 17 | Prepare to Run |
| 18 | Sensor Save |
| 19 | Need FAC |
| 20 | Error |

### Sensor State Flags

| Bit | Flag |
|-----|------|
| 0 | Bosch LSU4.2 Sensor Detected |
| 1 | Bosch LSU4.9 Sensor Detected |
| 2 | NTK L#H# Sensor Detected |
| 3 | NTK LHA Sensor Detected |
| 4 | Heater PID Locked |
| 5 | Using Free-Air Cal |
| 6 | Free-Air Cal Required |
| 7 | Lambda Data Valid |

## Setup in RomRaider

1. Install the plugin by placing `aemcan.plugin` in the RomRaider `plugins/` directory
2. Launch RomRaider Logger
3. Go to the **Plug-ins** tab and select **AEM UEGO Wideband [CAN / J2534]**
4. In the plugin settings, set the J2534 library name:
   - **Linux**: `libop20pt32` (default)
   - **Windows**: `op20pt32` (default)
5. Click **Connect** on the plugin
6. The Lambda/AFR value will appear in the Parameters list

### Custom J2534 Library Path

If your Tactrix J2534 library is in a non-standard location, edit the plugin file:

```
datasource.class=com.romraider.logger.external.aemcan.plugin.AemCanDataSource
datasource.j2534library=/path/to/your/libj2534.so
```

## AEMnet CAN Protocol Reference

This plugin implements the AEMnet CAN bus protocol as documented by AEM Electronics.

**Message ID**: `0x000A0000` (AEM Wideband)
**Period**: 50ms continuous (20 Hz)
**Data Length**: 8 bytes

### Byte Layout

| Byte | Field | Type | Description |
|------|-------|------|-------------|
| 0-1 | Lambda | 16-bit unsigned | Lambda value * 10000 |
| 2-3 | AFR | 16-bit unsigned | AFR value * 683 (approx) |
| 4 | System Volts | 8-bit unsigned | Supply voltage * 10 |
| 5 | Heater Volts | 8-bit unsigned | Heater drive voltage * 10 |
| 6 | Flags | 8-bit | Sensor state bitmask (see table above) |
| 7 | State | 8-bit | Sensor state code (see table above) |

## Building

```bash
cd RomRaider
JRE_DIR=/usr/lib/jvm/java-25-openjdk-amd64 ant build-linux
```

The plugin classes are compiled into the main `RomRaider.jar`.

## License

This plugin is released under the GNU General Public License v2.0, same as RomRaider.

## References

- [AEM X-Series UEGO Product Page](https://www.aemelectronics.com/)
- [AEMnet CAN Bus Protocol Documentation](http://aemelectronics.com/?q=forum/dbc-files-can-configuration-downloads-requests-share)
- [RomRaider](http://www.romraider.com/)
- [Tactrix OpenPort 2.0](https://tactrix.com/)
