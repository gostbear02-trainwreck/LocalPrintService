# LocalPrintServiceAndroid
An attempt at bypassing stupid spyware

Experimental, local-only Android PrintService for the PD-A4 thermal printer. Java, Android 12+ (API 31), no third-party runtime libraries and no INTERNET permission.

## Setup (once)
Install a test APK, open Android Settings > Connections > More connection settings > Printing > Local Print Service, enable it, and open its settings/add-printer screen. Grant Nearby devices permission, scan for the PD-A4 BLE printer, and save it. In any app that supports Android printing, choose Local PD-A4. The service connects when a job is queued; no separate document import is required.

The experimental APK also includes a normal launcher icon which opens the same settings screen. Long-press the icon to access App info or uninstall. Debug APKs are automatically signed by Gradle; builds made with different debug keys cannot update each other in place. Uninstalling clears saved printer and preferences. A persistent release key is deferred until the driver is working.

## Print options and diagnostics
Android's print menu provides standard paper size, orientation and copies. More options (if exposed by the system print UI) opens job-specific darkness, brightness, contrast, black threshold, document/photo rendering, alignment, fixed page versus fit-to-content, paper size and tear margin. All paper settings are in Print Options rather than the main configuration screen. Automatic uses each received PDF page's dimensions; explicit Letter, Legal, A4 and custom length (50–500 mm) set physical output size without changing the source application's layout. Fit-to-content disables the paper size selector, ignores its stored value, and trims the received page. Use Remember to save changes as defaults, or set defaults directly from the printer configuration. Document mode defaults to threshold 128 with zero brightness/contrast adjustment; photo mode uses Floyd–Steinberg error diffusion. The system preview may not reflect these adjustments.

Advanced Bluetooth settings in configuration allow packet sizes 64/128/200/244 and delay 5–80 ms; restore returns to 200 bytes / 5 ms. MTU is checked before transmission. Check connection and battery verifies the model and reports negotiated MTU and standard BLE Battery Service level if exposed. The on-demand connection check also sends the Fichero reference's proprietary battery, status and combined device-info queries and records raw FF01/FF03 responses locally. These are not decoded into a percentage until verified against the PD-A4. Raw device-info replies may include device identifiers. No proprietary status queries are sent while printing; low-battery warnings await verification. There is no background status polling. Multiple copies currently transmit sequentially without a tear-off pause: use one copy at a time during testing.

## First hardware test
Use a one-page sample Letter PDF, one copy. Default darkness is Dark (15), adjustable in settings. The printer is advertised from the saved address; availability is checked on connection. Do not use real customer data until the test build is verified.

## Protocol
Verified in the independent browser tests: FF00 service, FF02 writes without response, FF01 notifications, model query 10 FF 20 F0 returns PD-A4. 1632-dot raster width, 8 dots/mm, GS v 0 monochrome raster, 200-byte chunks and 5 ms pacing produced a correctly sized 11-inch page. No GS FF. Native Bluetooth behavior, MTU negotiation, multi-page/copies, roll trimming and completion are still untested. No automatic retransmission of a partially sent page. Job completion means transmitted, not sensor-verified physical completion.

Paper modes: fixed Letter/A4/Legal or configured custom size via native print menu; fit-to-content is a setting which trims bottom white space from each page and optionally adds a tear-off margin. Android still lays out a finite page. Fixed pages include no extra feed. Printable width is limited to 204 mm and source aspect ratio preserved. Error/status/flow control beyond model identification remains to be validated.

## Build
Java 17, Android SDK 35, Gradle 8.9. In GitHub Actions select Build experimental APK and click Run workflow. The workflow always checks out experimental, even if main is selected in the branch menu. Only the workflow file is installed on main; app code remains experimental. No automatic build on commits or tags.
The APK version is 1.0.NN, where NN is the GitHub Actions run number padded to at least two digits (e.g. 1.0.01, 1.0.02, 1.0.100). Android versionCode uses the same run number. A rerun of an existing run retains its number; failed runs can leave gaps. The downloaded artifact and APK include the version. Local gradle :app:assembleDebug builds without Actions use 1.0.00. Debug signing is automatic; persistent signing is deferred. The repository does not yet include a Gradle wrapper.
