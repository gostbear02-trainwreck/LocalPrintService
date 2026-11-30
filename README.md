# Local Print Service

Offline Android Bluetooth LE print service and technical protocol reference for PD-A4 portable direct thermal printers (203 dpi), including tested Gloryang/Jadens-branded hardware.

The purpose is native Android printing without a manufacturer companion app, cloud service, account or Internet permission. Print PDFs, invoices and other documents from the normal Android Print menu.

## Compatibility

- Android 12 or later, Bluetooth Low Energy.
- Tested PD-A4 firmware: V3.1.0_YCK. Other models and firmware are not yet verified.
- 1632-dot monochrome raster (204 bytes per row), 8 dots/mm.
- BLE GATT service FF00; FF02 writes, FF01 notifications, optional FF03 diagnostics.
- GS v 0 raster transmission: tested at 200-byte chunks and 5 ms pacing.
- Continuous roll, Letter/A4/Legal and configurable narrow paper widths.

## Development and documentation

**[Experimental branch and detailed driver documentation](https://github.com/gostbear02-trainwreck/LocalPrintService/tree/experimental)**

The experimental README contains setup, printer commands, raster encoding, tested timing, battery and status decoding, privacy details, source navigation and build instructions.

The previous development build 1.0.10 compiled successfully; manual page confirmation and improved BLE connection recovery still need hardware testing. This repository is being initialized with the sanitized development history. Source code and the manual APK build workflow will be available after that history is transferred. No stable signed release is available yet.

Main is reserved for release documentation and the manual build entry point. Active application development belongs on experimental.

## Privacy

The existing driver uses Bluetooth scan/connect and optional notifications. No Internet, location, contacts, call logs or SMS permissions. No cloud dependency or analytics SDK. Do not publish raw diagnostics containing printer MAC addresses or serial numbers.

Independent project; not affiliated with the printer manufacturers. Compatibility with other devices marketed under the same brand is not guaranteed.
