# Local Print Service — Android PD-A4 Bluetooth thermal printer driver

> Migration status: This branch contains the sanitized technical documentation. The existing application source and 79-commit sanitized development history are awaiting transfer from the local backup. Source-file links and build instructions describe the existing driver and will become usable once the transfer is complete. The last successful build before migration was 1.0.10.

**Offline, native Android PrintService for the PD-A4 / PD-A4-series portable full-page direct thermal printer (203 dpi), including the tested Gloryang/Jadens-branded PD-A4 hardware.** Prints PDF documents, invoices, receipts and images through Android's system Print menu using Bluetooth Low Energy (BLE), without the manufacturer's companion app, a cloud account, or Internet access.

This experimental repository also documents the printer's observed BLE GATT protocol, vendor-specific commands, ESC/POS-style GS v 0 raster encoding, packet pacing, paper geometry and status responses so developers can reproduce the working driver on other platforms.

> Compatibility is based on the tested PD-A4 unit, not a guarantee for every printer sold under the same retail brand. This is an independent implementation, not an official manufacturer driver or a universal ESC/POS driver.

## Hardware and compatibility

| Item | Tested or implemented value |
| --- | --- |
| Printer model query | ASCII `PD-A4` |
| Device model pattern | `PD-A4_XXXX` |
| BLE advertised name pattern | `PD-A4_XXXX_BLE` (suffix varies by unit) |
| Tested firmware | `V3.1.0_YCK` |
| Retail identification | Gloryang/Jadens portable thermal printer, Amazon ASIN B0CYP944DP (tested purchase identification) |
| Print technology | Monochrome direct thermal, continuous roll |
| Resolution | Nominal 203 dpi, 8 dots/mm |
| Raster width | 1632 dots, 204 bytes/row, 204 mm marking width |
| Configurable loaded roll width | 57–216 mm, including 3-inch, 4-inch, A4 and US Letter |
| Android | Android 12+ (minimum API 31); tested on Samsung Galaxy S22+, Android 16 |
| Connection | Bluetooth LE GATT, not classic Bluetooth SPP, Wi-Fi, USB or IPP |
| Application ID | `org.localprint.android` |
| Runtime | Java; Android framework APIs; no third-party runtime libraries |

The BLE address is discovered and stored locally per installation; no device address is embedded in the driver. Do not hardcode the tested printer's address, serial number or device-name suffix. The actual width of a loaded roll is not automatically detected. Other PD-A4 firmware revisions, rebadged units, paper widths and Android devices need independent testing.

## Features and setup

- Native Android printing from any compatible application; no separate document-import step.
- PDF rendering locally, proportional page scaling, alignment, adjustable darkness, brightness, contrast and black threshold; document and dithered photo modes.
- Standard Letter, Legal and A4 lengths, custom length and fit-to-content; narrow-roll scaling.
- Sequential pages and copies, configurable tear-off delay (default 10 seconds), optional manual page confirmation.
- Short calibration test page, local Bluetooth diagnostics, battery readings and pre-print readiness checks.
- Can coexist with other Android print services; tested with Brother Print Service Plugin enabled.

1. Install an experimental APK. Open **Local Print Service** from its launcher icon, or Android Settings → Printing → Local Print Service → Settings/Add printer. On Samsung, the path is Settings → Connections → More connection settings → Printing.
2. Enable the print service, grant Nearby devices permission, scan for the PD-A4 BLE printer and save it.
3. Open a document in an app supporting Android Print, choose **Local PD-A4**, and select paper size, orientation and copies.
4. Use the system's More options entry (where available) for printer-specific settings, or set defaults in the plugin's configuration. Select the actual loaded roll width. Use Remember to persist job-specific options.
5. Start with a non-sensitive test document. For the built-in calibration page, select Short test (8.5 × 2 in), landscape if necessary, and Fixed size / Automatic. It contains text, fine lines, gray samples and a nominal 25 mm square. The Android layout and loaded roll width can change its physical dimensions.

Debug APKs are automatically signed. An APK signed by a different debug key cannot update the existing installation; uninstall/reinstall clears the saved printer and settings. Stable release signing is deferred.

## Privacy and permissions

The manifest requests only:

| Permission | Purpose |
| --- | --- |
| `BLUETOOTH_SCAN` (neverForLocation) | Discover nearby BLE printers |
| `BLUETOOTH_CONNECT` | Connect and exchange printer commands |
| `POST_NOTIFICATIONS` | Optional manual page confirmation and low-battery notifications (Android 13+) |

There is no INTERNET permission, account, cloud service, advertising SDK, analytics SDK, location permission, contacts, SMS or call-log access. No storage permission is needed. Android passes the print document through its PrintService API; the service copies it into private cache for seekable PDF rendering and attempts to unlink it immediately after opening. Diagnostic logs contain printer metadata, raw responses, sizes and progress, not document text or images. Raw device-info replies can include addresses and serial numbers: redact those before sharing logs.

## Developer reference: Bluetooth LE GATT

The following is the working PD-A4 protocol used in this Android driver and established by independent browser-based experiments. All command bytes below are hexadecimal.

| GATT UUID (16-bit) | Role |
| --- | --- |
| `FF00` | Vendor service |
| `FF02` | TX: characteristic write without response |
| `FF01` | RX: notifications, model and diagnostic replies |
| `FF03` | Optional extra diagnostic notification/indication channel; meaning not established |
| `2902` | Client Characteristic Configuration Descriptor (CCCD) |

Expand short UUIDs using the Bluetooth base UUID, e.g. service `0000ff00-0000-1000-8000-00805f9b34fb`. Enable FF01 notifications through its CCCD before sending the model query. Subscribe to FF03 only as supported by its characteristic properties.

The Android implementation connects using TRANSPORT_LE, requests MTU 247, checks the negotiated result (240 observed), discovers services, subscribes to notifications and verifies the printer via `10 FF 20 F0`. The model response must equal ASCII PD-A4 after removing NULs and trimming. GATT writes are serialized and their local completion callbacks awaited. These callbacks do **not** acknowledge physical printing or printer buffer capacity.

### Commands

| Operation | Hex bytes | Evidence / behavior |
| --- | --- | --- |
| Identify model | `10 FF 20 F0` | FF01 ASCII PD-A4; verified |
| Firmware query | `10 FF 20 F1` | Reference command; not separately validated by this Android driver |
| Serial query | `10 FF 20 F2` | Reference command; not separately validated by this Android driver |
| Set darkness | `10 FF 10 00 nn` | nn = 05 (light), 0A (medium), 0F (dark/default) |
| Enable printer | `10 FF FE 01` | Part of verified print sequence |
| Wake-up | Twelve `00` bytes | Part of verified print sequence |
| Center alignment | `1B 61 01` | Part of verified print sequence; raster itself controls content alignment |
| Raster image | `1D 76 30 00 xl xh yl yh …` | Uncompressed GS v 0 raster |
| End print | `10 FF FE 45` | Part of verified print sequence |
| Battery query | `10 FF 50 F1` | Observed FF01 reply `00 pp` |
| Readiness/status | `10 FF 40` | Observed single-byte FF01 bitmask |
| Combined device info | `10 FF 70` | Observed pipe-delimited ASCII reply |

### Working print sequence and pacing

For each page (after connection and optional pre-print diagnostic queries):

1. Write darkness, enable printer, twelve zero bytes, and center command in that order. The native driver waits 80 ms after each command.
2. Send the raster header and payload as one ordered byte stream, split into **200-byte chunks**, with a **5 ms** delay after each completed local write. The last chunk may be shorter.
3. Wait 500 ms after the raster.
4. Send `10 FF FE 45`, wait 80 ms plus 3000 ms for settling.
5. Only if another sheet remains, apply the configured inter-page pause or manual confirmation. No extra feed command is sent.

The default pacing was established by real hardware tests, not guessed from nominal BLE throughput. An earlier browser experiment with 100-byte chunks / 25 ms delays produced substantially elongated output (a nominal 50 mm square became approximately 74 mm tall; a Letter page extended to roughly 18 inches). Switching to 200 bytes / 5 ms restored the expected geometry. These observations are hardware-specific; the precise cause of the elongation is not established.

Do **not** append `1D 0C` (GS FF) to this PD-A4 sequence: it produced excessive blank paper feed in testing. Do not assume generic receipt-printer cut/feed commands are appropriate for this continuous full-page roll printer. No status queries are interleaved with raster writes. No automatic retransmission once a page has begun transmitting.

The Android configuration permits 64/128/200/244-byte chunks and 5–80 ms delays for experiments. A write payload must fit negotiated MTU minus 3 bytes; 244 bytes will not fit the observed MTU of 240. Defaults are 200/5. A lower packet size or slower delay is not necessarily safer on this hardware.

### Raster layout (GS v 0)

Header: `1D 76 30 00 xl xh yl yh`

- `xl + 256*xh`: bytes per raster row, **204** for this implementation (hex CC 00).
- `yl + 256*yh`: number of raster rows, little-endian.
- Follow with exactly bytes-per-row × rows bytes of pixel data, row-major, top to bottom.
- 1 = black/heated dot; 0 = white/no marking. The most significant bit is the leftmost pixel in each byte.
- Native raster height limit: 4000 input rows, up to 4240 after optional tear-off margin. These are application safety limits, not established printer hardware maxima.

US Letter at 8 dots/mm: 11 × 25.4 × 8 ≈ 2235 rows. Header `1D 76 30 00 CC 00 BB 08`; payload 455,940 bytes; complete raster 455,948 bytes. This full-stride encoding remains in use even when printing on narrow paper.

Example packing logic (language-independent pseudocode):

```text
stride = 204
rows = round(length_mm * 8)
payload = zero_bytes(stride * rows)
for each black pixel (x, y):
    payload[y * stride + floor(x / 8)] |= 0x80 >> (x % 8)
header = [0x1D, 0x76, 0x30, 0x00, 0xCC, 0x00,
          rows & 0xFF, (rows >> 8) & 0xFF]
send header + payload using the tested sequence above
```

### Page geometry and image rendering

Android renders the PDF supplied by the system spooler, not necessarily the original document before Android applies its layout. Automatic uses each received PDF page's dimensions. Explicit Letter, Legal and A4 set physical target dimensions; custom length is 50–500 mm. Fixed mode adds no extra feed. Fit-to-content trims blank bottom raster rows and appends a configurable 0–30 mm margin.

The native renderer uses Android PdfRenderer, a white bitmap, proportional fit without distortion, and configurable horizontal alignment. Document mode thresholds luminance (default 128); photo mode applies Floyd–Steinberg error diffusion. Both ultimately produce one-bit monochrome data. Brightness and contrast are adjustable.

Loaded roll width is independent of document size. Full width / Letter (216 mm) uses all 1632 dots. Other widths use a centered marking band of approximately (roll width − 12 mm) × 8 dots/mm, capped at 1632 dots. The 6 mm per-side allowance is conservative, not a measured hardware requirement. Center the stock between the guides. Standard/automatic page length shrinks proportionally when width is reduced; literal custom length stays fixed. Actual 3- and 4-inch roll alignment needs testing; scaling was verified using those settings on full-width paper. Pixels outside the marking band remain white.

### Battery and status response decoding

The tested printer does not expose a usable standard BLE Battery Service (180F / 2A19). The driver tries it first, then the vendor query.

- `10 FF 50 F1` → FF01 two-byte `00 pp`, where pp is an unsigned integer 0–100. Observed `00 64` = 100% when fully charged, and `00 61`, `00 62`, `00 63` during subsequent use (97–99%). Charge-scale accuracy at low charge is still unverified. Conflicting or invalid replies are rejected.
- `10 FF 70` → seven ASCII fields separated by pipes. Observed format (unit-specific fields redacted): `PD-A4_XXXX|<classic-address>|<ble-address>|V3.1.0_YCK|<serial>|100|20`. Field 6 (one-based) agrees with the battery percentage. Final field's meaning/units remain unverified; do not assume it is a confirmed shutdown timer.
- FF03 `01 03` has been seen asynchronously during queries. It is **not** decoded as a battery value or readiness flag.

`10 FF 40` returns a single-byte FF01 bitmask. Bits are interpreted as follows:

| Value (hex) | Meaning | Evidence |
| --- | --- | --- |
| 00 | Ready | Observed |
| 01 | Busy / printing | Implemented vendor mapping; not physically confirmed |
| 02 | Cover open | Observed combined with 04 as 06 |
| 04 | Paper absent | Observed with cover closed |
| 06 | Cover open + paper absent | Observed; blocked job and successful user Restart tested |
| 08 | Low battery voltage | Implemented vendor mapping; not physically confirmed |
| 10 | Print-head overheating | Implemented vendor mapping; not physically confirmed |

The service checks readiness before printing even if percentage battery warnings are disabled. A recognized fault blocks the job before raster transmission. A missing or unknown response alone does not block printing. Diagnostic queries are bounded in time and raw replies are retained locally. No live flow-control or mid-page status monitoring has been established.

## Job handling, connection recovery and notifications

The service serializes jobs, checks the saved printer's identity, spools PDFs locally and renders each page in turn. Android handles the print queue and standard failure/restart notifications. Completion means all print data was transmitted, not sensor-confirmed physical completion.

The latest implementation adds up to three attempts for selected transient BLE setup failures, a 250 ms delay before MTU negotiation, bounded orderly disconnect, and reconnect backoff of 1.5/3 seconds between retries. It logs GATT status and negotiated MTU. These changes are intended to address intermittent MTU timeouts and immediate disconnects seen in 1.0.09; hardware validation is pending. No automatic retry of raster transmission.

**Page separation:** 0, 5, 10, 15, 20 or 30 seconds of additional pause; default 10. Applies between pages and copies but not after the last sheet. Timed pauses keep the BLE connection open. The 10-second option was physically tested in 1.0.09.

**Wait for confirmation:** optional notification with Continue and Cancel print. Closes BLE while waiting, reconnects and checks readiness before the next sheet, and rejects repeated/stale button actions. Expires after 15 minutes. Grant notification permission and enable the Page confirmation notification channel before using it. If permission is missing at the start of a manual multi-sheet job, the job stops before printing. If permission is revoked or the wait expires mid-job, remaining sheets are not sent. Android Restart may reprint earlier sheets after failure. This mode is implemented in 1.0.10 but still needs device testing.

**Battery warnings:** configurable 10–30% threshold (default 20%), optional monitoring before printing. A missing reading does not itself block printing; vendor percentage is still labeled experimental. Notification if allowed, otherwise a toast. No background battery polling. Low-battery behavior still needs testing.

## Validation status (2026-11-30)

| Feature | Status |
| --- | --- |
| Native full-width Letter printing | Physically verified |
| Calibration page, 25 mm square, short roll length | Physically verified |
| Document/photo modes | Physically verified |
| Narrow-width proportional scaling (3 / 4 inch) | Verified on full-width stock |
| Actual narrow roll alignment | Pending |
| Multipage output and adjustable 10-second pause | Physically verified in 1.0.09 |
| Battery reporting at high charge | Observed and cross-checked |
| Low-battery warning at threshold | Pending |
| Cover-open/paper-absent detection and Android Restart | Physically verified |
| Brother print plugin coexistence | Verified enabled alongside Local Print Service |
| Transient BLE retries and manual confirmation | Built in 1.0.10; hardware testing pending |
| Other Android devices and PD-A4 firmware | Pending |
| Stable signed release | Pending |

## Source map and build instructions

Source under [app/src/main/java/org/localprint/android](app/src/main/java/org/localprint/android/):

| File | Responsibility |
| --- | --- |
| [PdA4Transport.java](app/src/main/java/org/localprint/android/PdA4Transport.java) | BLE GATT, model checks, protocol, status/battery, raster transport |
| [PdA4Raster.java](app/src/main/java/org/localprint/android/PdA4Raster.java) | PDF-to-monochrome raster, scaling and paper geometry |
| [LocalPrintService.java](app/src/main/java/org/localprint/android/LocalPrintService.java) | Android printing framework, discovery, queue and job lifecycle |
| [PrintOptions.java](app/src/main/java/org/localprint/android/PrintOptions.java) | Per-job options and persisted defaults |
| [PrintOptionsActivity.java](app/src/main/java/org/localprint/android/PrintOptionsActivity.java) | Default / advanced print options UI |
| [PrintNotifications.java](app/src/main/java/org/localprint/android/PrintNotifications.java) | Private local notifications and page confirmation |
| [SettingsActivity.java](app/src/main/java/org/localprint/android/SettingsActivity.java) | Discovery, connection checks and configuration |
| [TestPage.java](app/src/main/java/org/localprint/android/TestPage.java) | Local calibration PDF |

Build with Java 17, Android SDK 35, Gradle 8.9 and Android Gradle Plugin 8.7.3. No Gradle wrapper is currently included. Local build: `gradle :app:assembleDebug`.

On GitHub Actions, select **Build experimental APK** → Run workflow. The workflow always checks out experimental, even if main is selected in the branch menu. Builds are manual; no automatic compilation on commits. Version is 1.0.NN using the workflow run number (local build 1.0.00); versionCode is the run number, minimum 1. Debug signing is automatic. Download the versioned APK from the run's artifacts. Main is reserved for the project overview and manual build workflow, not active app source. On migration to this new repository, the Actions counter starts over; version continuity must be configured before the first new build.

## Related independent protocol experiments

The PD-A4 browser-based reference work is in [fichero-printer-WD, experimental branch](https://github.com/gostbear02-trainwreck/fichero-printer-WD/tree/experimental), especially [BLE client](https://github.com/gostbear02-trainwreck/fichero-printer-WD/blob/experimental/js/bluetooth/bleClient.js), [ESC/POS protocol helpers](https://github.com/gostbear02-trainwreck/fichero-printer-WD/blob/experimental/js/protocol/escpos.js) and [PD-A4 test page](https://github.com/gostbear02-trainwreck/fichero-printer-WD/blob/experimental/pd-a4-test.html). These are related experimental references, not dependencies of the Android app.

Search terms: Android PrintService, Android print service plugin, PD-A4 printer driver, Jadens portable thermal printer, Gloryang A4 thermal printer, Bluetooth Low Energy printer protocol, BLE GATT FF00 FF01 FF02 FF03, 203 dpi A4 thermal raster, GS v 0 ESC/POS image, offline printing, PDF thermal printing, continuous roll, narrow paper, 1632 dots, no Internet permission.

This documentation distinguishes observed behavior from untested commands and assumptions. It does not claim compatibility with every Jadens, Gloryang, PD-A4 or ESC/POS printer.
