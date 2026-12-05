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

### Observed hardware findings (2026-12-04)

- USB product string: `EPSON L3210 Series`; manufacturer `EPSON`; VID `0x04B8`; PID `0x1188`.
- Interface 0: class/subclass/protocol `0xFF/0xFF/0xFF`; endpoints `0x81` Bulk IN and `0x02` Bulk OUT, max packet 64.
- Printer interface 1: class `0x07`, subclass `0x01`, protocol `0x02`; endpoints `0x83` Bulk IN and `0x04` Bulk OUT, max packet 64. USB Printer Class protocol `0x02` means a bidirectional interface with Bulk OUT and Bulk IN; it does not identify a printer language and is not IPP-over-USB (`0x04`). User reports USB permission granted. The follow-up screenshot shows `GET_PORT_STATUS 0x18` (selected, paper present, no error) and the read-only interface claim/release succeeded.
- Epson's official L3210 product specification lists `ESC/P-R, ESC/P Raster` as printer languages. The user-described L3215 / detected L3210 Series unit has now physically printed the captured page over direct USB OTG. The reported chassis model should still be checked before recording the exact retail model name as verified.
- Wi-Fi NSD result: `Epson L3250 @ htech-HP-Laptop-15-bs0xx`, host `192.168.31.102`, port `631`, DNS-SD queue path `/printers/Epson-L3250`. This is a discovered IPP service candidate. Queried IPP attributes, submitted job, and physical output have not yet been captured. Do not record this as successful IPP printing until those steps are observed.
- User confirmed that this is a stale CUPS queue saved on the Mint server and that no physical printer is connected to that server; the active target printer is directly connected to the phone over USB OTG. Keep the queue out of the direct-USB validation path.

## Track A — Wi-Fi IPP implementation and validation

- The app uses `de.gmuth:ipp-client:3.5.1` to build a URI from the resolved `_ipp._tcp` host, port, and DNS-SD `rp` queue path. It requires an advertised queue path and does not hard-code the observed address.
- Printer selection is available from the discovered Wi-Fi printer list on Home. The preview submits only PDF, JPEG, or PNG if the queue advertises that exact MIME type in `document-format-supported`; unsupported formats fail with the formats reported by the queue. The app does not treat `PdfRenderer` as an encoder.
- The print request uses copies and, when advertised, color mode and matching A4/4×6 media attributes. Job ID and job state are polled into `PrintingProgressSheet`; the sheet shows indeterminate progress because percentage is not assumed. Cancel sends IPP Cancel-Job after the server has returned a job handle.
- App-side wire-up is implemented; physical validation remains pending. Record attribute results, returned job ID/state, cancellation result, and whether a page actually printed separately.

## Track B — USB ESC/P-R test-page POC

- App discovery reports endpoint direction/type/address and packet size. With USB permission, the app attempts a read-only open/claim/release check and requests the USB Printer Class GET_PORT_STATUS control-transfer status. Separately, the guarded captured-PRN replay POC can send data only after explicit user confirmation.
- Epson's official L3210 product page lists ESC/P-R and ESC/P Raster as supported printer languages. This confirms a model-family PDL candidate, not a complete public USB job sequence or exact L3215 identity.
- A community L3110 USB capture documents additional EJL/1284.4 and ESC/P-R job-setup commands; the capture notes that its end-of-page/end-of-job sequence is still unknown. Treat it as investigation material, not a verified recipe for this device.
- User supplied `l3215_test.prn` as a one-page pink-sky image capture generated by the Epson L3210 Windows driver. Read-only inspection recorded 6,772,637 bytes and SHA-256 `20ccb45ddf4b9878bb3939005c43ac82209e001c225078e0e02266ec6dc38073`. Recognizable markers include `@EJL` at offsets 5, 17, 65647, and 65659; `ESC @` at offsets 27 and 29; `ESC ( R` at offsets 31 and 65673, plus closing occurrences at 6772588 and 6772611. Marker inspection does not decode the raster data; the successful replay now validates this complete captured stream on the attached printer.
- A guarded raw-capture replay POC is wired for the exact observed VID/PID (`0x04B8:0x1188`), a class `0x07` / protocol `0x02` interface with a Bulk OUT endpoint, and granted Android USB permission. It claims the printer interface, streams the bundled capture in 4 KiB chunks with byte progress and cancellation, then releases the interface. It does not synthesize ESC/P-R or send a guessed sequence. The UI requires a deliberate confirmation tap; bytes accepted by `bulkTransfer` do not prove that a page printed.
- Hardware result (2026-12-04): user reports the pink-sky image printed successfully from the phone. The app screenshot shows `USB accepted 6772637 bytes`; it also shows the separate read-only port status as selected, paper present, no error. This validates the captured one-page stream and current USB transport for this attached unit. It does not authenticate the claimed Windows-driver provenance independently or establish a reusable ESC/P-R encoder.

### Epson ESC/P-R source review (2026-12-04)

- Epson's official L3210 specifications confirm the printer language includes ESC/P-R / ESC/P Raster.
- Epson's official Linux ESC/P-R manual describes a CUPS filter, not a standalone Android USB SDK or a byte-level protocol specification. It documents source under GPL terms and support processors x86-64 and ARMv7; it does not document Android/arm64 support or a pure-Kotlin encoder.
- That manual says “Epson Ink Jet printers” generally and does not identify PID `0x1188` or certify this exact L3210 unit's USB job framing. Exact per-model source/PPD support and complete start/end job bytes remain unverified.
- Decision: retain the user-supplied full `.prn` as the verified guarded replay POC for this attached unit. Physical output is confirmed by the user. Do not infer a reusable encoder from one capture.

## Phase 2 — Protocol and IPP-over-USB verification

- Compare observed USB interface descriptors and endpoint types with the applicable USB Printer Class / IPP-over-USB specification.
- Verify whether an interface is class `0x07` and protocol `0x04` for IPP-over-USB; protocol `0x02` means a bidirectional USB Printer Class interface, not an ESC/P-R declaration. Identify bulk endpoints and permission/claim behavior without sending a document.
- For Wi-Fi printers, query IPP attributes and record supported document formats, media, and printer state before choosing a payload.
- Confirm exact model/firmware support from primary vendor or driver sources. Select one specific transport and document format for the first print test.
- Treat generic port 9100, CUPS, Gutenprint, HPLIP, and vendor PDLs as separate hypotheses requiring model-specific evidence.

## Phase 3 — Single-printer test-page POC

- Select one hardware-validated connection path and one exact printer.
- Send a small, known test page using only the verified protocol and format. Report byte transfer/job state separately from physical success.
- First POC passed (2026-12-04): the bundled 6,772,637-byte Epson driver capture was sent from the Android phone over USB OTG; user confirmed the pink-sky page printed. This is a successful captured-job replay, not yet a general PDF/photo conversion pipeline.
- Handle cancellation, USB detach, failed writes, printer errors, and cleanup before expanding the device matrix.
- Only after this POC succeeds should the project choose a reusable print backend or add further models.

## Explicitly deferred

- No assumption that `AndroidCupsPrint` supplies native CUPS `.so` libraries or USB printer drivers.
- No assumed Gutenprint support for Epson L3215 and no assumed HPLIP/`foo2zjs` support for an unspecified HP LaserJet MFP.
- No Bluetooth SPP fallback for ordinary printers; thermal support requires an exact model and verified command dialect.
- No PDF/photo raster-to-printer pipeline until Phase 2 identifies the target's accepted format or driver.
