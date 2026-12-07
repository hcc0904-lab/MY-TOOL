# 🚌 1878 國光客運全路線即時地圖 & 手機小工具

完整串接公路客運即時動態資訊網（`taiwanbus.tw`）即時資料，同時呈現 **1878 全系列 8 條路線**（主線 `1878` 去/返程、`1878A` 假日動線、`1878B` 南港起訖、`1878C` 南港假日動線）的地圖車輛位置與站牌預估到站現況。

---

## 📁 專案結構

- [`web/`](web/)：Python 本機/區網 Web Server + 手機 PWA（免編譯 APK，手機瀏覽器即可加入主畫面）
  - [`web/bus_service.py`](web/bus_service.py)：`taiwanbus.tw` `type=4`（即時車況/到站時間）與 `type=5`（路線軌跡 Polyline 與站點座標）非同步平行擷取與解析模組
  - [`web/server.py`](web/server.py)：零額外相依套件之多執行緒 HTTP Server + API Proxy
  - [`web/static/index.html`](web/static/index.html)：OpenStreetMap + Leaflet 即時地圖與「小工具總覽」面板
- [`android/`](android/)：Android Studio 原生 Kotlin App（含 **Android 桌面即時小工具 Widget** + 內嵌即時地圖）
  - [`Bus1878WidgetProvider.kt`](android/app/src/main/java/com/bustool/bus1878/Bus1878WidgetProvider.kt)：手機桌面小工具，一次列出 8 條 1878 系列路線行駛車輛與到站時間，支援「⟳ 一鍵即時更新」與點擊路線跳轉地圖
  - [`MainActivity.kt`](android/app/src/main/java/com/bustool/bus1878/MainActivity.kt)：WebView 整合原生 Kotlin API 橋接（無 CORS 限制）顯示全路線即時地圖

---

## 🚀 方案一：立刻啟動手機網頁版 / PWA（免 Android Studio）

1. 在電腦端使用專案虛擬環境啟動伺服器：
   ```powershell
   c:\Users\07887\my-tool\venv\Scripts\python.exe c:\Users\07887\my-tool\bus_1878_tracker\web\server.py
   ```
2. 啟動後終端機會顯示本機與區網網址，例如：
   - 電腦測試：`http://127.0.0.1:8780`
   - 手機開啟（同一 Wi-Fi）：`http://<你的電腦IP>:8780`
3. 在手機瀏覽器（Android Chrome / iOS Safari）選擇「**加到主畫面**」，即可像 App 一樣在手機桌面一鍵開啟「即時地圖」與「小工具總覽」，每 15 秒自動更新。

---

## 📱 方案二：Android 原生 App + 桌面小工具 Widget

1. 使用 **Android Studio** 開啟目錄 `c:\Users\07887\my-tool\bus_1878_tracker\android`。
2. 等待 Gradle Sync 完成後，點選 `Build` → `Build Bundle(s) / APK(s)` → `Build APK(s)`，或直接連接手機 Run。
3. 安裝後，在手機桌面長按空白處 →「**小工具 (Widgets)**」→ 找到「**1878 全路線即時現況**」拖曳到桌面：
   - 桌面小工具會一次顯示 `1878 去/返`、`1878A 去/返`、`1878B 去/返`、`1878C 去/返` 共 8 條路線的即時狀態。
   - 點擊右上角 **`⟳`** 可立即抓取最新公車動態（同時每 15 分鐘自動背景更新）。
   - 點擊任一條路線，會直接開啟 App 地圖並聚焦在該路線上。
