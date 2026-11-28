# AEM X-Series UEGO Wideband AEMnet Plugin for RomRaider (Windows)

## Overview

This plugin reads AEM X-Series UEGO wideband data (Lambda, oxygen percentage,
voltages, sensor state and status flags) from AEMnet CAN bus via a J2534
pass-through device such as the Tactrix OpenPort 2.0 on Windows.

The AFR convertors in RomRaider derive AFR from Lambda (default gasoline
14.7:1), so AFR does not need to be decoded from the CAN frame.

## Hardware Requirements

- **AEM X-Series UEGO Wideband** (30-0300, 30-0310, 30-0333, 30-0334, etc.)
- **Tactrix OpenPort 2.0** J2534 interface (or another J2534 CAN device)
- **Windows** 7/8/10/11 with the device drivers installed
- Vehicle with an active 500 kbit/s CAN bus (OBD-II port connected)

## Software Prerequisites

1. Install the Tactrix OpenPort 2.0 driver/software and verify the device
   works with EcuFlash.
2. The J2534 DLL must be registered under
   `HKLM\SOFTWARE\PassThruSupport.04.04` with a `CAN` value and a
   `FunctionLibrary` value pointing at the DLL. RomRaider discovers it with
   `J2534LibraryLocator`. The plugin menu lets you pick a discovered library
   or enter a different one.

## Wiring

```
AEM Wideband CAN-H  ->  Vehicle CAN-H (OBD-II pin 6)
AEM Wideband CAN-L  ->  Vehicle CAN-L (OBD-II pin 14)
AEM Wideband +12V   ->  Vehicle +12V (OBD-II pin 16)
AEM Wideband GND    ->  Vehicle GND (OBD-II pin 4/5)
```

AEMnet is 29-bit, 500 kbit/s. The X-Series UEGO broadcasts every 10 ms
(100 Hz) on IDs `0x00000180` through `0x0000018F` (one ID per controller).

## Logged Channels

| Channel | CAN bytes | Type | Scaling |
|---------|-----------|------|---------|
| Lambda | 0-1 | unsigned 16-bit, big-endian | 0.0001 Lambda/bit (0 - 6.5535) |
| Oxygen | 2-3 | signed 16-bit, big-endian | 0.001 %/bit |
| System Volts | 4 | unsigned 8-bit | 0.1 V/bit (0 - 25.5 V) |
| Heater Volts | 5 | unsigned 8-bit | 0.1 V/bit (0 - 25.5 V) |
| State Flags | 6 | bitmask | see table below |
| Sensor State | 7, bits 0-4 | 5-bit code | see table below |

AFR is available through RomRaider's Lambda-to-AFR convertors (e.g. AFR
Gasoline = Lambda x 14.7) on the Lambda channel.

### Sensor State Codes

| Code | State | Code | State |
|------|-------|------|-------|
| 0 | Reset | 11 | Start FAC |
| 1 | Warm Up | 12 | FAC |
| 2 | Stabilize | 13 | Detect Sensor |
| 3 | Read Nernst Pump | 14 | Read Junction Temp |
| 4 | Equalize | 15 | Evap Startup |
| 5 | Read Rcal | 16 | Sensor Type |
| 6 | **Run** (normal operation) | 17 | Prepare to Run |
| 7 | Overheat | 18 | Sensor Save |
| 8 | Overcool | 19 | Need FAC |
| 9 | Heater Short | 20 | Error |
| 10 | Heater Open | | |

Byte 7 bit 6 = Sensor Fault, bit 7 = Fatal Error. These are reported as part
of the State Flags channel; the decoded state is masked to 5 bits.

### State Flags (Byte 6)

| Bit | Flag |
|-----|------|
| 0 | Bosch LSU4.2 detected |
| 1 | Bosch LSU4.9 detected |
| 2 | NTK L#H# detected |
| 3 | NTK LHA detected |
| 4 | Heater PID locked |
| 5 | Using Free-Air Calibration |
| 6 | Free-Air Calibration required |
| 7 | Lambda data valid |

## Setup in RomRaider (Windows)

1. Copy `aemcan.plugin` into the RomRaider `plugins/` directory.
2. Rebuild the JAR with `ant build-windows` (the plugin classes are compiled
   into `RomRaider.jar`).
3. Launch RomRaider Logger and open the **Plug-ins** menu.
4. Choose **AEM UEGO Wideband [CAN / J2534]** to select the J2534 library.
   "Auto" uses the library registered for CAN in the Windows registry.
5. Check **AEM UEGO Wideband [CAN]** (and any other channels you want) in the
   parameter list and start logging.

## Custom J2534 Library

Use the plugin menu, or add the following line to `aemcan.plugin` (note the
`4` in `j2534library`):

```
datasource.j2534library=C:/Program Files (x86)/OpenECU/OpenPort 2.0/drivers/openport 2.0/op20pt32.dll
```

A bare DLL name works if the DLL is on `java.library.path` or PATH.

## Troubleshooting

- **"Failed to open J2534 device"** - check the driver, Device Manager and
  the registry key above. Try selecting the full DLL path from the plugin
  menu. On 64-bit Java, note that `op20pt32.dll` is a 32-bit DLL and requires
  a 32-bit JVM.
- **"Failed to connect CAN channel"** - verify the OpenPort is plugged into
  the vehicle and pin 16 has battery voltage.
- **"No AEMnet messages"** - check CAN-H/CAN-L wiring and that the wideband
  has power. Confirm another device is not transmitting on IDs 0x180-0x18F.
- **Values look like GPS data** - an old build may still be filtering on
  `0x000A0000`, which belongs to the AEM GPS gauge / VDM, not the wideband.

## Building

```bash
cd RomRaider
ant build-windows
```

## License

GPL v2.0, same as RomRaider.

## References

- AEMnet CAN Bus Protocol documentation (AEM Electronics)
- AEM X-Series UEGO 30-0300 owner's manual - AEMnet ID 0x180-0x18F, 100 Hz
- `ECU-Link/aem_wb.py` (AemnetDecoder) - independently verified decoder
- RomRaider J2534 API (`J2534Impl`, `J2534LibraryLocator`)
