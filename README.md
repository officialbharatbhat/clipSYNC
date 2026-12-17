# clipSYNC

**clipSYNC** is a fast, end-to-end encrypted cross-device clipboard, screenshot, OTP, and remote utility sync suite for Android, PC (Python), and Web.

Built for low-overhead background operation: when devices share the same Wi-Fi/LAN, clips and full-resolution screenshots transfer directly over local TCP with zero cloud database writes. When devices are on different networks, it seamlessly falls back to Supabase Realtime with AES-256-GCM encryption.

## Features (v3.3.7)

- **1-Tap Deep Freeze QS Tile (Zero-Lag Gaming)**: Tap the **clipSYNC** Quick Settings tile before gaming to cleanly stop all services, kill `logcat`, unbind listeners, and terminate the app process (`0% CPU`, `0 MB RAM`, zero `InputDispatcher` or `MulticastLock` overhead). Tap again after gaming to resume instantly.
- **1-Tap Pairing Bundle**: Export/import Supabase URL, API Key, Room ID, and E2E Secret Key in a single copy-paste string.
- **Pinned Quick Snippets & Export**: Pin reusable templates that survive history clears, auto-clean old clips (`24h`/`7d`), and export history to `Downloads/*.txt`.
- **Remote Grab Clipboard (`Pull Clip`)**: Remotely pull the current clipboard from another online device on demand.
- **Quiet Hours, Sync Stats & Smart Chips**: Silent night schedule, LAN vs Cloud data-saved counter, optional screenshot auto-delete after sync, 1-tap Blocked Apps presets, plus WhatsApp, Call, Email, Clean, and Share chips.
- **1-Tap Receive-Only Mode**: Toggle on your Primary phone to receive clips/OTPs/screenshots from other devices without auto-sending copies from your main device.
- **Notification Word & Character Counter**: Incoming text notifications show live word & character counts in the header while copying only the clean text.
- **Lock-Screen & Doze-Safe Sync**: 5-minute LAN peer retention, 45s Doze-safe keepalive, missed-clip catch-up, and automatic unlock clipboard re-apply.
- **End-to-End Encryption**: PBKDF2-HMAC-SHA256 key derivation (`10,000` iterations, room-salted) + AES-256-GCM (`12`-byte IV, `128`-bit tag) compatible across Android, PC, and Web.
- **Wi-Fi Direct LAN-First Sync**: Automatic UDP peer discovery (`48912`) + Presence LAN IP exchange + direct TCP transfer (`48913`, up to `16 MB` original PNG/JPG) with zero Supabase SQL quota usage on same Wi-Fi.
- **True Background Auto-Copy (Android 10-17)**: Event-driven root `logcat` watcher (`ClipboardService`) + Accessibility Service support with zero idle polling.
- **Auto Screenshot Sync & Auto-Save**: Detects new screenshots, sends original quality over LAN (or auto-fitted WebP over Cloud), and auto-saves received screenshots to `Pictures/clipSYNC/`.
- **Zero-Touch Auto-Forward OTP**: `ClipNotificationListener` detects incoming SMS/App OTPs and forwards clean codes as 30-second self-destructing Ghost clips.
- **1-Tap Direct Inject & Auto-Type OTP**: Inject incoming clips or OTPs directly into the focused input field via root (`input text`) or Accessibility paste fallback.
- **Live Battery % + Charging & Remote Ring**: View online devices' battery levels in real time and trigger a remote alarm/vibration to locate a misplaced phone.
- **Shared Live Scratchpad**: Sync quick notes across devices without cluttering clipboard history.
- **Smart UPI & IP Action Chips**: Detects UPI IDs (`Pay UPI`) and IPv4 addresses (`Copy IP`) automatically.
- **Remote Screenshot Capture ("Snap Screen")**: Capture and pull an original-quality screenshot from another rooted device on demand.
- **6 Dedicated Notification Channels**: Independent sound/importance controls for Background Status, Text Clips, Screenshots & Images, OTP & Ghost Alerts, Remote Link Handoff, and Find Phone / Ring Alerts.
- **PC & Web Companions**:
  - `pc/clipsync_pc.py` - Cross-platform Python desktop daemon
  - `web/clipSYNC-web.html` - Single-file zero-install browser companion

## Supabase Backend Setup (Self-Hosted)

Create a free project on [Supabase](https://supabase.com) and run this SQL in the **SQL Editor**:

```sql
create table if not exists public.clips (
  id bigint generated always as identity primary key,
  room_id text not null,
  sender_id text not null,
  payload text not null,
  created_at timestamptz not null default now()
);

create index if not exists clips_room_created_idx
  on public.clips (room_id, created_at desc);

alter table public.clips enable row level security;

create policy "Allow insert for clipSYNC" on public.clips
  for insert with check (true);

create policy "Allow select for clipSYNC" on public.clips
  for select using (true);

create policy "Allow delete for clipSYNC" on public.clips
  for delete using (true);

alter publication supabase_realtime add table public.clips;
```

Then copy your **Project URL** and **Anon Public Key** into **clipSYNC -> Settings** on each device and match the same **Room ID** and **Sync Passphrase**.

## Android Setup

1. Install the APK on your devices (`Android 10+` / `minSdk 29`).
2. Open **Settings**, enter your Supabase URL, Anon Key, Room ID, and Passphrase.
3. **Rooted devices (recommended)**: Tap **Root One-Tap Setup** to auto-grant `READ_LOGS`, `READ_MEDIA_IMAGES`, `READ_CLIPBOARD`, `SYSTEM_ALERT_WINDOW`, battery whitelist, Accessibility Service, and `ClipNotificationListener`.
4. **Non-rooted devices**: Enable Accessibility Service and Notification Access manually from Settings.

## Building from Source

### Android Studio / Desktop
```bash
./gradlew assembleDebug
```

### Termux (ARM64 Android)
```bash
gradle assembleDebug
```

### Signed Release Build
Create a `keystore.properties` file in the project root (ignored by git):
```properties
storeFile=clipsync-release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=clipsync
keyPassword=YOUR_KEY_PASSWORD
```
Then run:
```bash
gradle assembleRelease
```

## License

MIT License - Copyright (c) 2026 Bharat Bhat
