# Architecture Overview: PocketPrint 📐

## High-Level Architecture

PocketPrint follows modern Android architectural guidelines, emphasizing separation of concerns, testability, and reactive UI updates using Jetpack Compose and Kotlin Coroutines.

```
┌───────────────────────────────────────────────┐
│                  UI Layer                     │
│      (Jetpack Compose, Material 3, ViewModels)│
└───────────────────────┬───────────────────────┘
                        │ UI State / Events
                        ▼
┌───────────────────────────────────────────────┐
│                 Domain Layer                  │
│       (Use Cases: PrintNote, DitherImage)     │
└───────────────────────┬───────────────────────┘
                        │ Repository Interfaces
                        ▼
┌───────────────────────────────────────────────┐
│                  Data Layer                   │
│  (BluetoothRepository, PrinterDataSource, DB) │
└───────────────────────┬───────────────────────┘
                        │
                        ▼
┌───────────────────────────────────────────────┐
│            Hardware / Platform                │
│    (Android Bluetooth Adapter / Sockets / BLE)│
└───────────────────────────────────────────────┘
```

## Component Breakdown

### 1. UI Layer (`ui/`)
- Built entirely with **Jetpack Compose** and **Material 3**.
- State management via `ViewModel` exposing immutable `StateFlow`.
- Screens: ScannerScreen, PrinterDashboardScreen, NoteEditorScreen, ImageStudioScreen, SettingsScreen.

### 2. Domain Layer (`domain/`)
- Contains business logic, print queue management, and formatting rules.
- Pure Kotlin use cases for image conversion, text wrapping, and command generation.

### 3. Data / Hardware Layer (`data/`)
- **BluetoothManager**: Manages Bluetooth Classic socket connections and BLE characteristics.
- **PrinterProtocol**: Translates high-level print commands into byte arrays specific to target printer models (ESC/POS, Paperang commands).
- **ImageProcessor**: Handles bitmap manipulation, scaling, and dithering algorithms.
