# PocketPrint Stack and Hardware Validation Plan

## Project baseline

- Android application written in Kotlin with Jetpack Compose and Material 3.
- `minSdk = 26`, `targetSdk = 37`.
- USB host discovery uses Android's `UsbManager` and `UsbDeviceConnection` APIs.
- Wi-Fi IPP discovery uses Android `NsdManager` and DNS-SD service type `_ipp._tcp`.
- Candidate network IPP client: `de.gmuth:ipp-client:3.5.1` (MIT). It is only a candidate for network IPP; it does not provide USB transport or convert arbitrary documents to printer-specific data.
- PDF inspection/rendering can use Android `PdfRenderer` (API 21+), page by page. Rendering does not establish printer-language support.

## Validation rule

Do not assume that a printer supports a driver, PDL, IPP, or IPP-over-USB based on its brand or USB class. Record the actual device and interface descriptors first. Do not bundle Linux/Termux `.so` files, CUPS filters, Gutenprint, HPLIP, or `foo2zjs` until Android ABI compatibility and support for the exact printer model have been verified.

## Phase 1 — USB and Wi-Fi discovery

This phase discovers devices and reports descriptors only. It must not send print data.

### USB OTG inspector

- Enumerate already-connected USB devices on app start and refresh on USB attach/detach broadcasts.
- Inspect each device's interfaces; treat class `0x07` (`USB_CLASS_PRINTER`) as a printer-class candidate. Do not reject a device solely because its device-level class is not `0x07`.
- Request Android USB permission for printer-class candidates before relying on device strings or opening a connection. Verify permission results against `UsbManager.hasPermission`.
- Show product name, manufacturer, VID, PID, device class/subclass/protocol, and each interface's class/subclass/protocol on the Home printer card. Values may be absent; preserve VID/PID and descriptor data as the fallback identity.
- Mark interface protocol `0x04` on class `0x07` as an IPP-over-USB candidate. This is a descriptor observation only, not proof that an IPP client can communicate over Android USB endpoints.
- Handle detach by clearing permission-pending state and updating the UI. No `bulkTransfer` print path is part of Phase 1.

### Wi-Fi IPP discovery

- Discover `_ipp._tcp` using `NsdManager`; display service name, resolved address, and port.
- For `targetSdk 37`, explain and request `android.permission.ACCESS_LOCAL_NETWORK` at runtime before broad local-network discovery. Keep USB inspection usable if the user declines.
- Stop NSD discovery and release the multicast lock when the Activity stops. Keep callbacks and UI state lifecycle-safe.
- A discovered service is not yet a verified print target; no jobs are submitted in Phase 1.

### Phase 1 exit evidence

Record the phone model/Android version, exact printer product/manufacturer strings, hexadecimal VID/PID, device descriptors, all interface descriptors, and any `_ipp._tcp` name/address/port. Test with the Epson L3215 and the exact HP model number from its label.

## Track A — Wi-Fi IPP implementation and validation

- The app uses `de.gmuth:ipp-client:3.5.1` to build a URI from the resolved `_ipp._tcp` host, port, and DNS-SD `rp` queue path. It requires an advertised queue path and does not hard-code the observed address.
- Printer selection is available from the discovered Wi-Fi printer list on Home. The preview submits only PDF, JPEG, or PNG if the queue advertises that exact MIME type in `document-format-supported`; unsupported formats fail with the formats reported by the queue. The app does not treat `PdfRenderer` as an encoder.
- The print request uses copies and, when advertised, color mode and matching A4/A5/A6 media attributes. A6 is sent only when the queue advertises a matching media keyword. Job ID and job state are polled into `PrintingProgressSheet`; the sheet shows indeterminate progress because percentage is not assumed. Cancel sends IPP Cancel-Job after the server has returned a job handle.

## Track B — USB ESC/P2 printing & True-Color Staggered Nozzle Alignment

- App discovery reports endpoint direction/type/address and packet size. With USB permission, the app attempts a read-only open/claim/release check and requests the USB Printer Class GET_PORT_STATUS control-transfer status.
- The validated Epson L3210 path is Classic ESC/P2 raster over USB OTG Bulk OUT endpoint `0x04`; this is based on successful physical prints, not on the USB class descriptor alone.
- **Staggered Nozzle Bank Offsets & 2-Pass Interleave (2026-12-05)**:
  - Upgraded `Escp2RasterEncoder` with exact verified color-plane offsets from `simple_test.prn` analysis on Epson L3210:
    - Black (`color = 0`) & Cyan (`color = 2`): vertical offset = `0` rows (`y`).
    - Magenta (`color = 1`): encoder source-row delta = `-120` (`sourceY = y - 120`).
    - Yellow (`color = 4`): encoder source-row delta = `-240` (`sourceY = y - 240`).
  - Padded the scaled 360 DPI bitmap (`2880` px width) with 240 blank white rows at the bottom. The current calibrated Standard path begins its macro-band loop at `y = 240` and advances in 120-row bands; the per-color source row is `y + offsetDelta`.
  - Skips empty all-white color planes automatically to optimize transfer efficiency.
  - Applied Pass 1 (Even rows + `dy = 3`) and Pass 2 (Odd rows + `dy = 117`); `ESC ( $` repositions to the encoder's horizontal offset between raster planes.
  - Wired Print Document and Print Photo ("Print Now (USB)") to stream fully-aligned true-color print jobs directly over USB OTG Endpoint 0x04 with real byte progress.

## Phase 2 — Protocol and IPP-over-USB verification

- Compare observed USB interface descriptors and endpoint types with the applicable USB Printer Class / IPP-over-USB specification.

## Phase 3 — Single-printer test-page POC

- Select one hardware-validated connection path and one exact printer.
- Multi-band true-color page rendering via `Escp2RasterEncoder` with staggered nozzle offsets wired to USB OTG "Print Now".

## Explicitly deferred

- No assumption that `AndroidCupsPrint` supplies native CUPS `.so` libraries or USB printer drivers.
- No assumed Gutenprint support for Epson L3215.
- No Bluetooth SPP fallback for ordinary printers.

### Native Kotlin ESC/P2 Raster Engine Calibration (updated 2026-12-07)

- **Hardware and evidence:** Epson L3210 (`VID 0x04B8`, `PID 0x1188`), printer interface 1, Bulk OUT endpoint `0x04`. Captured Windows `.prn` files informed the framing and raster format; generated A4 documents and CMYK alignment bars have also been physically printed over direct USB OTG.
- **Origin calibration (`79b2663`, 2026-12-07):** The latest tested calibration adds this fixed `ESC ( c` setup command to both Draft and Standard jobs: `1B 28 63 08 00 2B 00 00 00 20 10 00 00`, and adjusts the first raster-band positions to align the printed origin (commit describes the measured origin as approximately `1.9 cm`). Keep this protocol calibration separate from user document margins. The current `ESC ( $` horizontal reset encodes `x_offset = 0`; do not document it as `0x30` / 48.
- **Standard:** `ESC ( U` = `1B 28 55 05 00 04 04 04 A0 05`; `ESC U 01`; 360×360 DPI, two-pass weave (`dy = 3`, then `dy = 117`), source offsets K=0, C=0, M=-120, Y=-240. The bitmap is padded by 240 rows; the current band loop starts at `y = 240` and advances by 120.
- **Draft:** `ESC ( U` = `1B 28 55 05 00 08 08 04 A0 05`; `ESC U 01`; 360 DPI horizontal / 180 DPI vertical, single-pass 60-row bands with `dy = 60`, source offsets K=0, C=0, M=-60, Y=-120. The bitmap is padded by 120 rows; the current band loop starts at `y = 120` and advances by 60. Draft is not bi-directional and its step is not `dy = 120` in the current encoder.
- **Photo modes:** `PHOTO` currently follows Standard's raster geometry and tone path. `STANDARD_VIVID` applies the current 1.25× saturation transform; the preview UI describes Photo High as using Standard settings. Do not document an unimplemented Photo gamma/density curve as active behavior.
- **Paper profiles:** USB page dimensions, raster dimensions, margins, and horizontal reset are held separately per paper profile in `PaperProfiles.kt`. A4 remains `2880 × 4128 px` Standard / `2880 × 2064 px` Draft, page setup `2976 × 4196` at 360-DPI units, horizontal reset `0`, top setting `0x2B`; preserve this hardware-tested calibration. A5 is `2004 × 2880 px` Standard / `2004 × 1440 px` Draft, page setup `2104 × 2976`, horizontal reset `448`, top setting `0x2B`; it has been physically printed, with margin/alignment still subject to the user's accepted tolerance. The photo paper option is named **A6** (not 4×6): its physical page is `105 × 148 mm`, and its captured Windows glossy PRN reports ESC(U units `2/1440, 2/1440, 1/1440`, ESC(S `2976 × 4196`, and first ESC($ x offset `387` in that capture's units. The app converts that x position to `97` units for its `4/1440in` horizontal unit. The current A6 raster canvas `1420 × 2030 px` Standard / `1420 × 1015 px` Draft and `0x2B` top setting are initial estimates; the glossy capture's media/quality commands are not copied into the app's plain-paper profile. **A6 USB output and margins still need physical validation.**
- **Custom content margins:** Print Preview passes Top/Bottom/Left/Right values in mm through `PrintOptions` to the USB bitmap renderer. The renderer converts them at 360 DPI and fits PDF pages, photos, and generated test pages inside the resulting centered safe rectangle. At least 20 mm of usable content width and height is required; the UI disables USB Print and the Activity has a second guard. Draft uses the virtual 360-DPI height for safe-area math, then applies its existing half-height output scale. `None`/Reset is `0 mm` on every side and preserves the current full-canvas fit. These margins do not alter `Escp2RasterEncoder` protocol calibration and are not sent to Wi-Fi IPP.
- **Raster header correction (`79b2663`):** The Standard pass-2 `ESC i` row-count high byte is emitted from `pass2Rows`, not `rowBytes`.
- **USB transfer and diagnostics:** USB chunks are 4096 bytes, `bulkTransfer` call timeout is 1000 ms, and failed writes retry every 500 ms for up to about 30 seconds per chunk. `GET_PORT_STATUS` is logged and checked around writes. A no-paper tray test still returned `0x18` throughout and all 84,344 bytes were accepted, so this generic status query is **not validated as a paper-out/jam interlock** on this Epson. “USB accepted” means host-to-printer transfer completed, not that the page physically finished printing.
- **In-app logs:** `AppLogger` keeps the latest 200 timestamped lines in memory; the Home screen dialog can copy or clear them. This is diagnostic logging, not persistent logging.

### Track C — HP LaserJet M1005 MFP (USB XQX + Pure-Kotlin JBIG1) (updated 2026-12-14)

- **Hardware and USB routing:** HP LaserJet M1005 (`VID 0x03F0`, `PID 0x3B17`) is a multifunction device whose Interface `0` (`0xFF`) is the scanner. `PrinterDiscoveryViewModel` dynamically selects the `USB_CLASS_PRINTER` (`0x07`, `protocol 0x02`) interface (Interface `1`) and Bulk OUT endpoint (`0x02`), checking `GET_PORT_STATUS` once before streaming and only retrying status checks when `bulkTransfer` returns `<= 0`.
- **XQX framing (`XqxRasterEncoder.kt`):** Pure-Kotlin Zenographics XQX encoder (`",XQX"` magic) emitting `START_DOC` (`1`), `START_PAGE` (`3` — A4 `600 DPI`, logical `4736 × 6700`, `VIDEO_BPP = 2` raster `9472 × 6824`), `JBIG_BIH` (`5`, 20-byte BIH: `xd=9472, yd=6824, L0=128, mx=16, my=0, order=0x03, options=0x5C`), `65,536`-byte bounded `JBIG_BID` (`7`) + `END_JBIG` (`6`) records (with `0x40000003` continuation marker only on the final record), `END_PAGE` (`4`), and `END_DOC` (`2`).
- **Pure-Kotlin ITU-T T.82 (JBIG1) encoder:** Floyd-Steinberg dithering (`lum >= 225f` pure white), `LRLTWO` 10-bit context (`prev1[x-3..x+2]` + `curr[x-4..x-1]`), `TPBON` (`0x195`), exact T.82 Table 24 113-entry QM tables (`QM_LSZ`, `QM_NLPS`, `QM_NMPS`, `QM_SWITCH`), and `arith_encode_flush()` + trailing-zero trimming (`SDNORM` `FF 02`). Zero GPL `libjbig` or NDK dependencies.
- **Validation & Developer Mode PRN capture:** Verified against `libjbig` (`jbgtopbm`) and physically printed on HP LaserJet M1005 over USB OTG (both synthetic geometry and full-page images). When `Developer Mode` is enabled in Settings, `MainActivity` saves `last_m1005.prn` to `getExternalFilesDir(null)` for offline inspection.

### Implemented Studio & Workflow Modules (updated 2026-12-14)

- **ID Card Studio (`IdCardScreen.kt`, `IdCardCropDialog.kt`):** Front/back CR80 (`85.6 × 54 mm`) interactive crop/rotate + A6 sheet composition.
- **Passport Photo Grid (`PassportScreen.kt`, `PassportCropDialog.kt`):** `35 × 45 mm` interactive cropper, A6 (`1×3`, `2×3`, `3×3`) and A4 (`1×5`, `2×5`, `3×5`) layouts, optional Name + `DOP` (`DD-MM-YYYY`) caption strip.
- **Camera Scan:** Google ML Kit Document Scanner (`play-services-mlkit-document-scanner`) producing multi-page PDFs routed directly into `PrintPreviewScreen`.
- **Print Queue & History (`PrintQueueScreen.kt`, `PrinterDiscoveryViewModel.kt`):** Live USB/Wi-Fi progress, Cancel, persistent `SharedPreferences` job history, and 1-Tap Reprint.
- **Settings, Theme & Welcome Tour (`SettingsScreen.kt`, `SettingsManager.kt`, `WelcomeScreen.kt`):** Light/Dark edge-to-edge status bar & high-contrast theme, Developer Mode toggle, Feedback/Printer Request dialog, and 5-slide Siya onboarding tour.
