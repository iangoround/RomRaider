# AEM X-Series UEGO Wideband OBD (CAN / J2534) Plugin for RomRaider

## Overview

This plugin polls the AEM 30-0334 X-Series UEGO wideband over OBD-II (CAN)
on the vehicle bus, using a J2534 pass-through device such as the Tactrix
OpenPort 2.0.

The gauge emulates an OBD ECU (default ECU #6):

- request CAN ID `0x7E6`
- response CAN ID `0x7EE`
- OBD mode `0x01`, PID `0x24` (O2 sensor 1, wide range)

The reply is an ISO-TP single frame. Lambda is decoded from the first two
data bytes: `lambda = ((A << 8) | B) / 32768`. This scaling was verified
against the gauge display with the ECU-Link tooling.

The AEMnet broadcast path (29-bit IDs `0x180-0x18F`) is **not** used: the
gauge's AEMnet pair is not wired to the vehicle CAN bus. The OBD interface is
already present on the same bus as the other vehicle modules.

## Hardware Requirements

- AEM X-Series UEGO wideband (30-0300, 30-0310, 30-0333, 30-0334, etc.)
- Tactrix OpenPort 2.0 J2534 interface (or another J2534 CAN device)
- Windows 7/8/10/11 with the device drivers installed

## Software Prerequisites

1. Install the Tactrix OpenPort 2.0 driver and verify the device works with
   EcuFlash.
2. The J2534 DLL must be registered under
   `HKLM\SOFTWARE\PassThruSupport.04.04` with a `CAN` value and a
   `FunctionLibrary` value pointing at the DLL. RomRaider discovers it with
   `J2534LibraryLocator`. The plugin menu lets you pick a discovered library
   or enter a different one.

## Wiring

The gauge is already connected to the vehicle CAN bus (OBD-II pins 6/14) and
switched power (pin 16) / ground (pins 4/5). No AEMnet wiring is required.

## Logged Channels

| Channel | Source | Notes |
|---------|--------|-------|
| Lambda | PID 0x24 bytes A/B | AFR conversions are provided by RomRaider (Lambda x stoich) |
| Sensor State | derived | 6 = Run when the reply is in range, 0 = invalid |
| State Flags | derived | 0x80 = data valid when the reply is in range |

The AEMnet-only channels (system volts, heater volts, raw oxygen percentage)
are not available over OBD and are not exposed by this plugin.

## Setup in RomRaider (Windows)

1. Copy `aemcan.plugin` into the RomRaider `plugins/` directory.
2. Rebuild the JAR with `ant build-windows`.
3. Launch RomRaider Logger and open the **Plug-ins** menu.
4. Choose **AEM UEGO Wideband [OBD CAN / J2534]** to select the J2534 library.
   "Auto" uses the library registered for CAN in the Windows registry.
5. Check **AEM UEGO Wideband [OBD CAN]** in the parameter list and start
   logging.

## Device sharing

The plugin opens its own J2534 device and ISO15765 channel. RomRaider's SSM
connection also opens the OpenPort. If the driver refuses a second channel,
`PassThruConnect` fails and the error is logged. In that case:

- log the AEM without the ECU connection, or
- use the ECU-side AEM bridge channels (the ROM polls the AEM and exposes the
  values as SSM RAM parameters), or
- run the OpenPort on a machine/driver that supports concurrent channels.

## Custom J2534 Library

Use the plugin menu, or add the following line to `aemcan.plugin`:

```
datasource.j2534library=C:/Program Files (x86)/OpenECU/OpenPort 2.0/drivers/openport 2.0/op20pt32.dll
```

A bare DLL name works if the DLL is on `java.library.path` or PATH.

## Troubleshooting

- **"Failed to open J2534 device"** - check the driver, Device Manager and
  the registry key above. On 64-bit Java, `op20pt32.dll` is a 32-bit DLL and
  requires a 32-bit JVM.
- **"Failed to connect ISO15765 channel"** - verify the OpenPort is plugged
  into the vehicle and pin 16 has battery voltage.
- **"No AEM OBD reply"** - confirm the gauge is powered, its OBD ECU number is
  6 (request `0x7E6`), and PID `0x24` is selected. Check CAN-H/CAN-L wiring.
- **Values look wrong** - the reply must contain `41 24`; other OBD traffic is
  ignored by the ID filter.

## Building

```bash
cd RomRaider
ant build-windows
```

## License

GPL v2.0, same as RomRaider.

## References

- AEM 30-0334 gauge manual
- `ECU-Link/aem_wb.py` (AemDecoder / WbReader) - independently verified decoder
- `ECU-Link/DIAGNOSTIC_TOOLING.md` sections 18-19 - protocol and lag tests
- RomRaider J2534 API (`J2534Impl`, `J2534LibraryLocator`)
