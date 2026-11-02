# Workspace Rules

## Python 執行環境

**執行 Python 時，一律使用專案根目錄的虛擬環境（venv）。**

- 虛擬環境路徑（Windows）：`c:\Users\07887\my-tool\venv\Scripts\python.exe`
- 虛擬環境路徑（Unix-like）：`c:\Users\07887\my-tool\venv\bin\python`

### 規則說明

1. **執行任何 Python 指令**前，必須先確認專案根目錄的 `venv/` 是否存在。
2. 若 `venv/` 不存在，應先執行以下指令建立虛擬環境：
   ```powershell
   python -m venv c:\Users\07887\my-tool\venv
   ```
3. 所有 Python 指令（包含 `python`、`pip`、執行腳本等）一律改用 venv 內的可執行檔：
   ```powershell
   # 執行 Python 腳本
   c:\Users\07887\my-tool\venv\Scripts\python.exe <script.py>

   # 安裝套件
   c:\Users\07887\my-tool\venv\Scripts\pip.exe install <package>
   ```
4. **禁止**直接呼叫系統全域的 `python` 或 `pip`，除非明確目的是建立新的 venv。
