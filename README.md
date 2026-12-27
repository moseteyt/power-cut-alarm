# power-cut-alarm

An Android app that turns an old phone into a mains power alarm: leave it plugged in, and when the electricity goes it sounds a siren, texts whoever you choose and writes down how long the cut lasted.

**English** · [Español](README.es.md)

| While there is power | During a power cut |
|---|---|
| <img src="docs/mains.png" width="280" alt="Main screen: there is power, with the button to stop watching and the alarm settings"> | <img src="docs/outage.png" width="280" alt="Power cut since 7:36 AM, with a button to stop the sound and until when the food is safe"> |

## Why

People ask for this to look after a freezer, a shop, a pump, a server or a relative's home. In the F-Droid forum's long thread of missing free apps, one user [asked for exactly this](https://forum.f-droid.org/t/what-types-of-apps-are-you-missing-from-the-foss-ecosystem/183/705) in 2024: *“an app that reports the power loss while charging and maybe the concurrent loss of the local wifi”*, so that a real cut can be told from somebody unplugging the phone.

## Alternatives

Google Play has closed apps that do part of this. Two open source ones deserve a look before you choose:

- [Flockle Grid Outage Monitor](https://github.com/bennymamo/PowerOutageMonitor) (GPL) does much more: Telegram and e-mail alerts, remote control, encrypted backups. Choose it if your router has a backup battery and you want alerts over the Internet.
- [OWO Volt](https://github.com/StarScientist7/owo-volt) (GPL) times and logs cuts too, along with a spoken “battery full” alarm and an anti-theft mode.

This one is for people who want the opposite: one screen, no accounts, no Internet permission, a check against Wi-Fi to avoid false alarms, and Spanish as well as English. As of December 2026, F-Droid finds nothing for “power failure” or “power outage”.

## What it does

- **Notices the cut** even with the screen off, waits as long as you say (from 0 seconds to 10 minutes) so that a flicker does not wake you up, and then sounds a siren at full volume, whatever the ringer is set to.
- **Tells a cut from an unplugged phone**, if you want: with “Alert only if Wi-Fi drops too”, it stays quiet while the router is still alive and alerts the moment it dies.
- **Texts up to 5 numbers** when the power goes, when it returns (with the length of the cut) and when the phone's own battery is nearly empty. Failed texts are retried, and the screen says whether the last one really left the phone. At most 10 alerts in 24 hours, so an unstable supply cannot run up a bill. Emergency and short numbers are refused.
- **Keeps a list of every cut** with start, length, battery and whether Wi-Fi dropped, and saves it as a spreadsheet: useful when you complain to the electricity company.
- **Tells you until when the food is safe** with the doors closed: 4 hours in the fridge, 24 in a half-full freezer and 48 in a full one, the figures given by [the FDA](https://www.fda.gov/food/buy-store-serve-safe-food/food-and-water-safety-during-power-outages-and-floods) and by [AESAN in Spain](https://www.aesan.gob.es/AECOSAN/web/noticias_y_actualizaciones/noticias/2025/alimentos_refrigerados.htm).
- **Comes back after a restart**, even before the phone is unlocked.

## Install

1. Download the APK from the [latest release](https://github.com/moseteyt/power-cut-alarm/releases/latest) with the old phone and open it. Android 8 or newer.
2. Open the app, press **Start watching** and fix whatever it lists under “Fix this first”.
3. Press **Try it now**, and then do the real test: pull the plug.

If you want text messages, Android 15 and later block them for apps installed outside a store. When that happens the app explains how to allow it: app settings → ⋮ → *Allow restricted settings* → Permissions → SMS.

## Limits

- **If the phone dies, so does the alarm.** An old battery may last only a couple of hours; the last text is sent at 15 %.
- **Texts need a SIM with credit and a working mobile network**, and antennas can also fall in a large blackout. There are no alerts over the Internet.
- It cannot tell a tripped breaker, a faulty charger or a loose plug from a cut in the street: it only knows that the charger is dead, and whether Wi-Fi dropped.
- Some manufacturers stop background apps whatever the user says. If the list of cuts has gaps, look your model up at [dontkillmyapp.com](https://dontkillmyapp.com).
- On Android 8 the system also asks for the phone permission: because of a bug, that version refuses to send texts without it. The app does not use it for anything else.
- A SIM with a PIN cannot send texts after a restart until somebody types it.
- With “Do not disturb” in total silence mode, Android also mutes this alarm.
- It is not a certified alarm. Do not trust it with medical equipment or anything on which a life depends.
- A phone that is always charging should lie on a hard surface, in sight, with its original charger. If the battery is swollen, do not use it.

## Privacy

The app has no Internet permission, so it cannot send anything over the network. Phone numbers, settings and the list of cuts stay on the phone. It asks Android whether Wi-Fi is connected, but never its name or your location.

## Development

Kotlin and Android's own views, with no libraries. All the decisions are in [`Rules.kt`](app/src/main/java/io/github/moseteyt/powercutalarm/Rules.kt), which knows nothing about Android.

```
./gradlew testDebugUnitTest lintDebug assembleDebug   # logic, lint and APK
./gradlew connectedDebugAndroidTest                   # on an emulator: it really cuts its power
```

GitHub runs both on every change, on Android 8 and Android 15.

## License

[MIT](LICENSE)
