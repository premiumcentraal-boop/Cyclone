# Cyclone 5.3.0-rc.1-telepathic.1 (517)

An owner test build on top of 5.3.0-rc.1. It is not a release. It updates 5.3.0-rc.1 and keeps its data.

## New

- **Wi-Fi link to Cyclone Workbench.** After pairing over USB, Workbench keeps working when the cable comes out. Commands and
  large data have their own encrypted connections. Every action has a number, so a lost connection never makes one run twice. Off
  until "Stay linked over Wi-Fi" is switched on in PC Gateway.
- **Full run records.** Cyclone writes down what each run saw, did and cost, with pictures, and hands it to Workbench. Off until
  "Keep full run records" is switched on in PC Gateway; Lab missions always keep one. Banking apps, passwords and codes are left
  out, and typed text is only counted, but a picture shows what was on the screen. Records are never in Android's backup and can
  be deleted in the same place.
- **Screen sharing as video.** A PC that can show it gets H.264 instead of separate pictures. It becomes less sharp before it falls
  behind. Android still asks each time sharing starts, and stops it when the phone locks.

## Fixed

- The "Sharing screen" pill had a window almost as large as the screen, which a PC saw as a black block.

## Not proven yet

Tested with unit tests and an Android 15 emulator. Speed, video smoothness, battery use and the link itself have not been measured on
a real phone.
