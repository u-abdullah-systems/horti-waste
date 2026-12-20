# Horti Waste

![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Firebase](https://img.shields.io/badge/Firebase-Cloud%20Firestore-FFCA28?logo=firebase&logoColor=black)
![Room](https://img.shields.io/badge/Room-SQLite%20Offline--First-3DDC84?logo=android&logoColor=white)
![Web Dashboard](https://img.shields.io/badge/Dashboard-Chart.js%20%2B%20ExcelJS-15803D)

An **offline-first horticulture waste segregation tracking system** consisting of a lightweight **Android app** for field collectors and a **real-time web dashboard** for supervisors.

Built to run smoothly even on low-end Android phones with unreliable mobile connectivity, Horti Waste lets collectors record each household's waste status (**Segregated** vs. **Mixed Trash**) in seconds while syncing live metrics, trends, and formatted Excel reports to supervisors.

---

## Key Features

### Android Collector App
- **Fast Household Logging (`Log Waste`)**
  - Compact block selector (**Types B–H**), numeric house field with `- / +` steppers, and optional **Auto-next house (+1)** toggle.
  - High-contrast **Segregated** vs. **Mixed Trash** selection cards with optional notes and haptic feedback.
  - Duplicate-visit alert warning if a house was already logged today (saving cleanly updates the entry).
  - Filterable **Today's Entries** list with one-tap status toggle and delete action.
- **History, Search & Reporting (`History & Totals`)**
  - Daily KPI cards (Total Visited, Segregated, Mixed, Compliance %) and compliance progress bar.
  - Interactive **Daily Segregation Trend** stacked bar chart with tap-to-inspect date tooltips.
  - Date archive chips and instant house lookup (search by house number or block prefix such as `G-`).
  - One-tap report sharing via the Android share sheet.
- **Supervisor-Gated Device Access**
  - Every new device generates a unique code (`HW-XXXX`) and sends an approval request with the collector's name.
  - Unapproved or blocked devices stay locked until authorized from the supervisor dashboard.
- **Settings & Personalization**
  - Light / Dark theme toggle, default block preference, auto-increment toggle, haptic toggle, editable staff name, local cache reset, and device unlink/logout.

### Live Web Dashboard (`app/dashboard.html`)
- **Real-Time Firestore Sync** — Updates KPIs, daily charts, and the house visits table automatically as collectors log entries.
- **Device Management** — Review pending collector devices and approve or block access in real time.
- **Customizable Workspace** — System/Light/Dark themes, chart day-range options, table pagination, density controls, and saved browser preferences.
- **One-Click Excel Export** — Generates a styled `.xlsx` report (via **ExcelJS**) containing separate **Visits** (with filters and color-coded status cells) and **Summary** sheets.

---

## Performance & Low-End Device Optimizations

Horti Waste is specifically tuned for budget Android hardware and limited storage:
- **Direct tab navigation** without simultaneous dual-screen crossfade animations.
- **Scoped state collection** per screen and subtab so typing in form inputs never recomposes entry lists.
- **Lazy lists & charts** (`LazyColumn` / `LazyRow`) with stable keys and `contentType` recycling.
- **Thread-local date formatting** to avoid repeated `SimpleDateFormat` allocations during scrolling and syncing.
- **Background aggregations** via `Dispatchers.Default` and debounced SQLite search queries (`150 ms`) and summary cloud writes (`500 ms`).
- **20 MB capped Firestore offline cache** plus **R8 code minification and resource shrinking** enabled for release builds.

---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Mobile UI** | Kotlin, Jetpack Compose, Material Design 3 |
| **Architecture & State** | MVVM (`ViewModel`), Kotlin Coroutines & `StateFlow` |
| **Local Persistence** | Room (SQLite) with indexed queries (`dateString`, `houseType`, `houseNumber`) |
| **Cloud Backend** | Firebase Cloud Firestore (offline persistence + real-time listeners) |
| **Web Dashboard** | HTML, CSS, JavaScript, Firebase JS SDK, Chart.js, ExcelJS |
| **Build Tooling** | Gradle (Kotlin DSL), KSP, GitHub Actions CI |

---

## Project Structure

```text
.
├── app/
│   ├── dashboard.html                # Single-file live supervisor web dashboard
│   ├── build.gradle.kts              # App module configuration & dependencies
│   ├── google-services.json          # Firebase Android config (replace with your own)
│   ├── proguard-rules.pro            # R8 keep rules for release builds
│   └── src/main/
│       ├── java/com/example/
│       │   ├── MainActivity.kt       # App entry point, navigation, and theme host
│       │   ├── data/
│       │   │   ├── local/            # Room database and DAOs
│       │   │   ├── model/            # Collection records & summary models
│       │   │   ├── repository/       # Repository with off-main-thread aggregations
│       │   │   └── sync/             # Firestore sync & device approval manager
│       │   ├── ui/
│       │   │   ├── components/       # Shared UI components, settings sheet, bar chart
│       │   │   ├── screens/          # Collection, History, and Device Approval screens
│       │   │   ├── theme/            # Material 3 colors, typography, and theme
│       │   │   └── viewmodel/        # Main CollectionViewModel
│       │   └── util/                 # Thread-local DateFormatters
│       └── res/                      # Drawables, launcher icons, and string resources
├── firestore.rules                   # Firestore security rules
└── .github/workflows/build.yml       # Automated debug APK build workflow
```

---

## Firestore Collections

- **`waste_collections`** — Individual daily records (`date`, `house`, `houseType`, `houseNumber`, `status`, `isSegregated`, `loggedBy`, `notes`, `timestamp`, `updatedAt`).
- **`daily_summaries`** — Per-day aggregated totals (`date`, `totalHouses`, `segregatedCount`, `mixedCount`, `segregationPercentage`, `lastUpdatedBy`, `updatedAt`).
- **`device_approvals`** — Registered collector devices (`deviceId`, `deviceCode`, `workerName`, `deviceName`, `model`, `androidVersion`, `status`, `requestedAt`, `updatedAt`).

---

## Getting Started

### Prerequisites
- **Android Studio** (JDK 17 / Android SDK 36)
- A **Firebase project** with **Cloud Firestore** enabled

### 1. Configure Firebase
1. Create a Firebase project and enable **Cloud Firestore**.
2. Register your Android app using the `applicationId` in `app/build.gradle.kts`, then place the downloaded `google-services.json` inside `app/`.
3. Deploy the included `firestore.rules` to your Firestore database.
4. For the web dashboard, update the `firebaseConfig` object inside `app/dashboard.html` with your Firebase project's web credentials.

### 2. Build the Android App
Open the project in Android Studio and run on a device/emulator, or build via command line:

```bash
./gradlew assembleDebug
```

For a minified release build (provide `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` environment variables):

```bash
./gradlew assembleRelease
```

### 3. Open the Web Dashboard
Open `app/dashboard.html` in any modern browser (or host it on Firebase Hosting / GitHub Pages / Netlify) to monitor live collections, approve devices, and download Excel reports.

---

## Roadmap

- QR / NFC gate stickers for 1-tap house lookup
- Bilingual **English / Urdu** interface toggle
- Weekly block leaderboards and estimated landfill / CO₂ diversion metrics
- Optional compressed photo evidence for mixed-waste entries
- Missed-house checklist mode and repeat mixed-waste alerts
- Hands-free voice logging support

---

## License

This project is open for evaluation and educational use. Update this section with your preferred license (e.g., MIT) before public distribution.
