# IntelliJ DeepSeek Status

A lightweight status bar widget for IntelliJ-based IDEs (IntelliJ IDEA, PyCharm, WebStorm, GoLand, etc.) that monitors DeepSeek API rate windows, current token pricing, and your account balance in real time.

## Features

* **Peak & Off-Peak Indicator:** Automatically tracks UTC peak windows and weekend/Chinese public holiday schedules so you know when 50% off-peak discounts are active.
* **Live Token Pricing:** Displays current per-1M token rates for `deepseek-flash` and `deepseek-v4-pro` (cache miss, cache hit, and output) based on the active rate period.
* **Account Balance Monitoring:** Optionally connects to the DeepSeek `/user/balance` endpoint using your API key to display your remaining credits directly in the IDE status bar.
* **Zero-Blocker Background Updates:** Polls balance and updates rate windows asynchronously without impacting IDE indexing or editor performance.

## Installation

### From Disk (GitHub Releases)
1. Download the latest `.zip` archive from the [Releases](../../releases) page.
2. Open your JetBrains IDE and go to **Settings / Preferences** -> **Plugins**.
3. Click the gear icon (⚙️) -> **Install Plugin from Disk...** and select the downloaded `.zip` file.
4. Restart the IDE if prompted.

## Configuration

1. Open **Settings / Preferences** -> **Tools** -> **DeepSeek Status**.
2. *(Optional)* Enter your DeepSeek API key to enable live account balance polling.
3. Click **Apply** — the widget will appear in the bottom-right status bar.

> **Note:** Your API key is stored locally using the JetBrains `PasswordSafe` credential store and is only sent directly to `https://deepseek.com`.

## License

MIT
