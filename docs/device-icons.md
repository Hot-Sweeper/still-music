# Icons of your own for devices (December 2026)

You can pick an icon for the home and for each device. It belongs to the device: the home keeps it and every device shows the same one. The logic is `app/device-icons.js` (the desktop and the home share it) and `DeviceIcons.kt` on Android; tests are in `server/test/device-icons.test.mjs`, `desktop/test/device-icons.test.mjs` and `DeviceIconsTest.kt`.

## How a device is named

The key is the device's name in lower case, without `.local`, `.lan` or `.home` at the end, with `-`, `_` and spaces as one space (`iconKey`). The home itself is `*home`. A device that is renamed starts without an icon again.

A phone connects by its model and plays by the name its owner gave it. The home learns the second one, and what kind of device it is, when the device opens its live line, and `GET /api/devices` gives it as `name`.

## What goes over the wire

`GET /api/library` always has all of them:

```json
{ "icons": { "*home": { "icon": "castle", "at": 1798250000000 }, "pixel 9": { "icon": "", "at": 1798250100000 } } }
```

A device sends its picks with `POST /api/changes`, in the same form. The newest `at` wins, a time in the future counts as now, and an empty `icon` means automatic. A pick raises the library's revision, so the other devices fetch it at once.

A home from before this ignores `icons` and never sends any. What was picked then waits on the device, which already shows it, until the home is updated.

`icon` is a name from the shared icon set. A device that does not have that glyph shows the automatic one, so newer apps can offer more.
