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
- The print request uses copies and, when advertised, color mode and matching A4/4×6 media attributes. Job ID and job state are polled into `PrintingProgressSheet`; the sheet shows indeterminate progress because percentage is not assumed. Cancel sends IPP Cancel-Job after the server has returned a job handle.

## Track B — USB ESC/P-R test-page POC & True-Color Staggered Nozzle Alignment

- App discovery reports endpoint direction/type/address and packet size. With USB permission, the app attempts a read-only open/claim/release check and requests the USB Printer Class GET_PORT_STATUS control-transfer status.
- **Staggered Nozzle Bank Offsets & 2-Pass Interleave (2026-12-05)**:
  - Upgraded `Escp2RasterEncoder` with exact verified color-plane offsets from `simple_test.prn` analysis on Epson L3210:
    - Black (`color = 0`) & Cyan (`color = 2`): vertical offset = `0` rows (`y`).
    - Magenta (`color = 1`): encoder source-row delta = `-120` (`sourceY = y - 120`).
    - Yellow (`color = 4`): encoder source-row delta = `-240` (`sourceY = y - 240`).
  - Padded the scaled 360 DPI bitmap (`2880` px width) with 240 blank white rows at the bottom and iterated the output position `y` from `0` to `originalHeight + 240` in 120-row macro-bands. The per-color source row is `y + offsetDelta`.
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

### Native Kotlin ESC/P2 Raster Engine Calibration (2026-12-05)

- **Protocol & Framing:** Verified native Kotlin `Escp2RasterEncoder` generating Classic ESC/P2 (`0x1B 0x69` / `ESC i`) raster streams wrapped in `REMOTE1` EJL job preamble/footer for Epson L3210 (`VID 0x04B8`, `PID 0x1188`, `Endpoint 0x04`).
- **Resolution & Print Quality Modes (Draft, Standard, Photo):**
  - `ESC ( U` resolution header configuration per quality mode:
    - **STANDARD**: 360×360 DPI (`1B 28 55 05 00 04 04 04 A0 05`), uni-directional (`1B 55 01`), 2-pass interleave (`dy = 3 + dy = 117`), offset `48` (`0x30`), nozzle offsets K=0, C=0, M=120, Y=240.
    - **DRAFT**: 180 DPI vertical spacing (`1B 28 55 05 00 04 08 04 A0 05`), bi-directional (`1B 55 00`), single-pass 60 rows (`dy = 120`), halved offsets K=0, C=0, M=60, Y=120.
    - **PHOTO**: 360×360 DPI, uni-directional, 2-pass interleave, with a richer ink-density dithering curve (gamma boost & lower droplet thresholds).
- **USB Bulk Transfer Resilience:**
  - `USB_BULK_TIMEOUT_MS` increased to `30_000` ms (30 seconds).
  - Chunk write loop includes a 500 ms retry loop (up to 30 seconds per chunk) when `bulkTransfer <= 0` to robustly handle printer maintenance/ink-charging pauses.
- **Hardware Verification:** Full-page A4 document and 4-color alignment bar test physically printed over direct USB OTG with razor-sharp text and aligned CMYK color bars across quality modes.
