# Changelog

## 1.0.0

Initial release.

### Added

- **Retarder Track** — train track that carries a pair of retarder pots between the rails, laid
  exactly like ordinary Create track (two clicks, automatic curve fitting, continuous extension).
  Connections, signals, stations and interlocking treat it as plain track.
- **Retarder Pot** — the same device as a standalone item. Use it on a level straight block of
  track to fit a pair of pots to that block, or anywhere else to place a ground unit that turns
  itself to face the nearest track.
- Level 45° diagonal track is supported alongside the two cardinal axes.
- Four critical-speed steps (3.6 / 4.0 / 4.5 / 5.0 km/h), cycled with Create's wrench.
- Braking applied through Create SimuRail's physical bogeys (optional dependency).
- **Engineer's Goggles** readout: step, critical speed, cap state, whether the pot is braking,
  and how it is mounted — plus the last train to pass: bogey style, axle count, load on that
  bogey, load per axle, the mass of that car and the mass of the whole coupled train.
  Car loads are solved as a rigid beam on equally stiff supports, so three- and four-bogey cars
  get a proper indeterminate distribution; a bogey that would be lifted off the rail is dropped
  and the rest is solved again.
- Wrench removal for pots fitted to existing track.
- `/create_railway_engineering pot probe` — prints the SimuRail link state, the active critical
  speed and the current braking range for the nearest device.
- Mod icon: the retarder track cut out of an in-game screenshot, on Create's blue grid badge.

### Notes

- Retarder Track keeps its pots on level straight runs only. **Curves, slopes and switches are
  laid as ordinary `create:track`**, so a line can run from a straight section into a curve
  without stopping halfway.
- Fitting a pot to existing track (the item) only accepts level, straight, joint-free blocks;
  curves, slopes and switches are refused with a message.
- Without SimuRail the devices still place, animate and report their own state; there is simply
  nothing to brake, and the load panel has no physical body to read.
