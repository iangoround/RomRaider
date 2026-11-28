# AEM X-Series UEGO Wideband CAN Bus Plugin for RomRaider (Windows)

## Overview

This plugin enables RomRaider Logger to read AEM X-Series UEGO wideband oxygen sensor data over CAN bus via a J2534 pass-through device (Tactrix OpenPort 2.0) on Windows.

## Hardware Requirements

- **AEM X-Series UEGO Wideband** (30-0300, 30-0310, 30-0333, 30-0334, etc.)
- **Tactrix OpenPort 2.0** J2534 interface
- **Windows** (7, 8, 10, 11)
- Vehicle with active CAN bus (OBD-II port connected)

## Software Prerequisites

1. **Tactrix OpenPort 2.0 drivers** installed on Windows
2. **J2534 library** (`op20pt32.dll`) accessible to Java:
   - The Tactrix installer registers the library in the Windows registry under `SOFTWARE\PassThruSupport.04.04`
   - RomRaider discovers it automatically via `J2534LibraryLocator`
   - Alternatively, place `op20pt32.dll` in a directory on `java.library.path`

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
| 6 | **Run** (normal operation) |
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

### Sensor State Flags (Byte 6 Bitmask)

| Bit | Flag | Description |
|-----|------|-------------|
| 0 | Bosch LSU4.2 | Bosch LSU 4.2 sensor detected |
| 1 | Bosch LSU4.9 | Bosch LSU 4.9 sensor detected |
| 2 | NTK L#H# | NTK L#H# sensor detected |
| 3 | NTK LHA | NTK LHA sensor detected |
| 4 | Heater PID | Heater PID control locked |
| 5 | Free-Air Cal | Using Free-Air Calibration |
| 6 | FAC Required | Free-Air Calibration required |
| 7 | Data Valid | Lambda data is valid |

## Setup in RomRaider (Windows)

### 1. Install Tactrix OpenPort 2.0

1. Install the Tactrix OpenPort 2.0 software/driver
2. Verify the device works with EcuFlash
3. Ensure `op20pt32.dll` is accessible (usually installed by the Tactrix installer)

### 2. Install the Plugin

1. Copy `aemcan.plugin` to the RomRaider `plugins/` directory
2. The plugin is compiled into `RomRaider.jar` — rebuild if adding new plugins:
   ```
   cd RomRaider
   ant build-windows
   ```

### 3. Configure in RomRaider Logger

1. Launch RomRaider Logger
2. Go to the **Plug-ins** tab
3. Select **AEM UEGO Wideband [CAN / J2534]**
4. The J2534 library defaults to `op20pt32` (Tactrix OpenPort 2.0 on Windows)
5. Click **Connect** on the plugin
6. The Lambda/AFR value will appear in the Parameters list

### 4. Custom J2534 Library (if needed)

If your Tactrix J2534 DLL is in a non-standard location, edit the plugin file:

```
datasource.class=com.romraider.logger.external.aemcan.plugin.AemCanDataSource
datasource.j253library=C:\Path\To\op20pt32
```

## AEMnet CAN Protocol Reference

This plugin implements the AEMnet CAN bus protocol as documented by AEM Electronics.

**Message ID**: `0x000A0000` (AEM Wideband)
**Period**: 50ms continuous (20 Hz)
**Data Length**: 8 bytes

### Byte Layout

| Byte | Field | Type | Description |
|------|-------|------|-------------|
| 0-1 | Lambda | 16-bit unsigned | Lambda value × 10000 |
| 2-3 | AFR | 16-bit unsigned | AFR value × 683 (approx) |
| 4 | System Volts | 8-bit unsigned | Supply voltage × 10 |
| 5 | Heater Volts | 8-bit unsigned | Heater drive voltage × 10 |
| 6 | Flags | 8-bit | Sensor state bitmask |
| 7 | State | 8-bit | Sensor state code (0-20) |

## Troubleshooting

### "Failed to open J2534 device"

- Verify Tactrix OpenPort 2.0 driver is installed
- Check Device Manager for the device
- Ensure `op20pt32.dll` is in the system path or `java.library.path`

### "Failed to connect CAN channel"

- Ensure the vehicle battery is connected (pin 16 of OBD-II)
- Verify the Tactrix is plugged into the vehicle OBD-II port
- Check that the vehicle CAN bus is active (engine running helps)

### "No AEM messages"

- Verify wiring: CAN-H to pin 6, CAN-L to pin 14
- Check that the AEM wideband has power (+12V to pin 16)
- Confirm sensor state is "Run" (code 6) in the RomRaider logger
- The AEM sends data at 20Hz — it may take a moment to appear

### J2534 Library Not Found

On Windows, RomRaider discovers J2534 libraries from the registry:
`HKEY_LOCAL_MACHINE\SOFTWARE\PassThruSupport.04.04`

To verify:
1. Open `regedit`
2. Navigate to `HKEY_LOCAL_MACHINE\SOFTWARE\PassThruSupport.04.04`
3. Look for a vendor key (e.g., "Tactrix") with `CAN` = 1 and `FunctionLibrary` pointing to `op20pt32.dll`

## Building

```bash
cd RomRaider
ant build-windows
```

The plugin classes are compiled into the main `RomRaider.jar`.

## License

This plugin is released under the GNU General Public License v2.0, same as RomRaider.

## References

- [AEM X-Series UEGO Product Page](https://www.aemelectronics.com/)
- [AEMnet CAN Bus Protocol Documentation](http://aemelectronics.com/?q=forum/dbc-files-can-configuration-downloads-requests-share)
- [RomRaider](http://www.romraider.com/)
- [Tactrix OpenPort 2.0](https://tactrix.com/)
