# Changelog

The section of a version becomes the text of its release.

## 0.1.0

First version. Find it in the openHAB Main UI under _Other Apps → Solar Energy Dashboard_.

- **Live power flow** between solar, battery, home and grid.
- **History:** power curves of any day, energy by week, month, year and in total, including how much of your power was your own. It uses the values your persistence service has stored, also from before the installation.
- **Finds your items by itself** for the Modbus Sungrow binding and the evcc binding. For any other system you pick them once in the settings.
- **Setup check** that names the channel to link if a value is missing.
- **Evening notification (optional)** with the energy of the day.
- English and German, light and dark, for phones, tablets and computers.

**Needs openHAB 5.3** or a later 5.x version. The [README](https://github.com/ericbodden/openhab-solar-energy-dashboard#readme) describes the setup and all settings.
