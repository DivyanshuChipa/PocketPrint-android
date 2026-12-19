# PocketPrint 🖨️✨
### *Native Offline & Wi-Fi Print Studio for Android*

**PocketPrint** (`v1.7.0`) is an Android print studio built with Jetpack Compose and Material 3 for shops, offices, and homes. It supports **direct USB OTG** printing (without needing a PC or external driver app) as well as **Wi-Fi IPP / Mopria** network printers.

---

## 📌 Status
🚀 **v1.7.0 — Hardware-Verified on Epson L-Series, HP LaserJet M1005 & Wi-Fi IPP**

---

## 🖨️ Supported Printers

- **Epson EcoTank & L-Series (USB OTG · Pure-Kotlin ESC/P2):**
  - Hardware-verified on **Epson L3210 / L3215 / L3250** (`360×360` Standard, `360×180` Draft, `Photo High`, `Photo Ultra 720 DPI`, `A4 / A5 / A6` profiles + custom margins).
- **HP LaserJet M1005 MFP (USB OTG · Pure-Kotlin XQX + ITU-T T.82 JBIG1):**
  - Hardware-verified `600 DPI` monochrome laser printing (`A4`, Floyd-Steinberg dithering, multi-page PDF support) with zero GPL/NDK dependencies.
- **Wi-Fi IPP / Mopria Printers:**
  - mDNS (`_ipp._tcp`) discovery and direct IPP `Print-Job` submission for network printers and Linux CUPS servers.

---

## 🚀 Features

- **Document & PDF Printing:** Multi-page PDF preview with `All / Odd / Even / Custom` page range selection, orientation, custom margins, and **Xerox Crisp B&W** high-contrast filter.
- **Photo Printing:** Bordered/borderless A4, A5, and A6 glossy photo printing with **Photo Ultra (720 DPI)** support.
- **Camera Scan (ML Kit):** Auto edge detection, perspective straightening, shadow removal, and multi-page PDF export directly into Print Preview.
- **ID Card Studio:** Front + Back CR80 (`85.6 × 54 mm`) interactive cropper + **ML Kit Scan & Clean** shadow removal on an A6 sheet.
- **Passport Photo Grid:** `35 × 45 mm` interactive cropper with A6 (`1×3`, `2×3`, `3×3`) and A4 (`1×5`, `2×5`, `3×5`) grids plus optional Name & `DOP` date strip.
- **2-in-1 / 4-in-1 Collage:** `2-in-1` A4 Landscape (`2× A5` halves) and `4-in-1` A4 Portrait (`4× A6` grid) with per-slot rotation and cut lines.
- **Print Queue & History:** Live USB/Wi-Fi progress, Cancel, persistent job history, and 1-Tap Reprint.
- **Developer Mode & Diagnostics:** Toggleable VID/PID, USB interface/endpoint inspector, PRN capture (`last_m1005.prn`), and in-app logs.

---

## 📂 Documentation & Links

- [Stack & Hardware Validation Plan](STACK.md) — Protocol calibration, USB OTG & IPP validation notes.
- [Upcoming Future Ideas](upcoming_future_idea.md) — Diary/Booklet imposition, ML Kit background removal, M438nda/Pantum roadmap.
- **Web & Privacy Policy:** [pocketprint.intratools.in](https://pocketprint.intratools.in) · [Privacy Policy](https://pocketprint.intratools.in/privacy)

---

## 🛠️ Tech Stack

- **Language:** Kotlin
- **UI Framework:** Jetpack Compose & Material 3 (Light & Soft Midnight Slate Dark themes + Siya onboarding tour)
- **Architecture:** MVVM + Kotlin Coroutines & `StateFlow`
- **Printing Protocols:** Native Kotlin `ESC/P2`, `XQX` + `ITU-T T.82 (JBIG1)`, and `IPP` (`de.gmuth:ipp-client`)
- **Min SDK:** API 26 (Android 8.0+)
- **Compile / Target SDK:** API 37

---

## 📄 License

See the [LICENSE](LICENSE) file for details.
