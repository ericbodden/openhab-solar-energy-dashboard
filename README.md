# Solar Energy Dashboard

<img align="right" src="doc/tour.gif" alt="Tour of the dashboard with sample data: live view, curves of a day, months and years" width="286">

<img align="right" src="doc/logo-readme.svg" alt="Logo: a sun with a wave" width="96" height="136">

**Your solar power at a glance. Install it, open it, done.**

This add-on for openHAB shows where power is flowing right now and how much energy you generated, stored, used and exchanged with the grid, from a single day up to all years.

### Why _this_ dashboard?

#### 🔌 Single-click install: No item mapping. No rules. No YAML

The dashboard finds your items by the channel they are linked to, whatever you called them.
It does this for the [Modbus Sungrow binding](https://www.openhab.org/addons/bindings/modbus.sungrow/) and the [evcc binding](https://www.openhab.org/addons/bindings/evcc/). For any other system you pick the items once in the settings.

#### 📊 Live power flow _and_ the complete history

Not just an animated picture of this moment: browse power curves of any day and energy by week, month, year and in total, including how much of your power was your own.

#### 🎯 Numbers you can trust

Counter resets, daylight saving time, gaps, an inverter that was offline: the dashboard handles them.
Estimates are marked with "≈", and what nobody recorded is shown as "–" instead of a made-up zero.
On a real Sungrow system, energy calculated from hourly averages was within 0.2 % of the inverter's own total counters.

#### ⏪ Your past is already there

The history does not start on the day of the installation. The dashboard reads what your persistence service has stored, three years in about five minutes.

#### 🩺 Tells you what is missing

The setup check shows which item was found for each value, and names the channel to link if there is none.

#### 🏠 Local and read-only

The page only talks to your own openHAB. No cloud, no extra account, and no command is ever sent to your devices. Only an optional [daily-production notification](#evening-notification), which is off by default, uses the openHAB Cloud.

#### When this is not (yet) for you

- You want detailed statistics about charging your car, costs or CO₂: use the interface of evcc.
- You want to design every pixel yourself or embed the flow between other widgets: use a widget from the marketplace.
- You run openHAB older than 5.3, or several inverters whose values have to be added up: the dashboard does not support that yet.

## Screenshots

| Now | Day | Year |
|-----|-----|------|
| ![Power flow in the house](doc/live.png) | ![Curves of a day](doc/day.png) | ![Bars of a year](doc/year.png) |

## Features

- **Live view:** animated power flow between solar, battery, grid and home, state of charge, today's energy and self-sufficiency
- **History:** power curves of any day, compared with the day before on request, and energy per week, month, year and in total
- **Two perspectives:** where the power of the home came from, and where the solar energy went
- **Forecast:** today's yield compared with the [Solar Forecast binding](https://www.openhab.org/addons/bindings/solarforecast/), found automatically
- **Car:** current charging power from evcc and its share of what the home uses
- **Dirty solar panels:** if you have an item that indicates the cleanliness of your panels in percent, the roof gets visibly dusty, and the dashboard tells you when cleaning is worthwhile and about how much energy the dirt costs a year. Because cleanliness estimation is highly setup-specific, this add-on does not calculate it itself; you need other means to do this.
- **Adapts to the system:** parts without data are hidden, for example the battery
- **Evening notification:** the solar energy of the day on your phone at sunset, if you want it
- **Light and dark** following the Main UI and the openHAB app, with **configurable colors**
- **Made for every screen:** phones, desktops, and tablets on the wall. In landscape the picture or chart is shown beside the values, without scrolling: large on a tablet, compact on a phone that is turned
- **English and German**

## Requirements

- openHAB 5.3 or a later 5.x version
- Items for at least solar power and grid power (or home power)
- For the history: a persistence service that can be queried for a period, such as rrd4j, InfluxDB or JDBC. MapDB only keeps the latest value and is not sufficient.

The history covers what your persistence service has stored. If it already holds data from before the installation, that data is used, too.

## Installation

The add-on is an alpha version in the Community Marketplace of openHAB.

1. In the Main UI go to _Settings → Community Marketplace_ and switch on _Show Unpublished Entries_. This is only needed during the alpha phase.
1. Open the _Add-on Store_, search for **Solar Energy Dashboard** and select _Install_.
1. Link items to the channels of your system as listed under [Automatic Detection](#automatic-detection), if you have not done so yet.
1. Show the panel on the right with the icon in the upper right corner, and select **Solar Energy Dashboard** under _Other Apps_. The address is `http://<openhab>:8080/solarenergydashboard/index.html`.

To update, uninstall the add-on in the store and install it again.

**Without the marketplace:** Download the JAR file from the [releases](https://github.com/ericbodden/openhab-solar-energy-dashboard/releases) and copy it into the `addons` folder of openHAB: `/usr/share/openhab/addons` for openHABian and Linux packages, or the folder mounted to `/openhab/addons` for Docker. To update, replace the file. To uninstall, delete it. Do not install the add-on both ways at the same time.

After the first start the add-on reads the existing history step by step, newest days first.
This is done slowly on purpose to spare small systems, about 4 to 5 minutes for three years. The page can be used in the meantime.

### Adding It to Your UI

Besides the tile under _Other Apps_ there are two ways to make the dashboard easy to reach. Both can be combined.

**A page of its own in the sidebar:** Go to _Settings → Pages_, add a page of type _Layout_, open its _Code_ tab and paste:

```yaml
config:
  label: Solar
  sidebar: true
  hideNavbar: true
slots:
  default:
    - component: oh-block
      config: {}
      slots:
        default:
          - component: oh-grid-row
            config: {}
            slots:
              default:
                - component: oh-grid-col
                  config: {}
                  slots:
                    default:
                      - component: oh-webframe-card
                        config:
                          src: /solarenergydashboard/index.html
                          height: 900
                          noBorder: true
                          noShadow: true
  masonry: []
  grid: []
  canvas: []
```

The dashboard shows an arrow that leads back to the Main UI, as the page has no header of its own.

**A card on an existing page:** Add a _Label Card_ to the page and set its action, or paste this as the code of the widget:

```yaml
component: oh-label-card
config:
  label: Solar
  icon: f7:sun_max
  action: url
  actionUrl: /solarenergydashboard/index.html
  actionUrlSameWindow: true
```

The same action works for buttons and list items. Append [parameters](#page-parameters) to open a certain view, for example `/solarenergydashboard/index.html?period=month`.

## Automatic Detection

Items are found by their channel link. The item type should match the channel, such as `Number:Power` and `Number:Energy`.

| Value | Sungrow channel | evcc channel |
|-------|-----------------|--------------|
| Solar power | `sg-total-dc-power` | `site-pv-power` |
| Grid power | `sg-export-power` | `site-grid-power` |
| Home power | `sg-load-power` | calculated |
| Battery power | `sg-battery-power-signed`, `sg-battery-power` or `sg-battery-power-wide-range` | `battery-power` of each battery, or `site-battery-power` |
| State of charge | `sg-battery-level` | `battery-soc` of each battery, or `site-battery-soc` |
| Charging power of the car | | `loadpoint-charge-power` (all charge points are added up) |
| Solar, total | `sg-total-pv-generation` | `site-pv-energy` |
| Direct use, total | `sg-total-direct-energy-consumption` | calculated |
| Grid import, total | `sg-total-import-energy` | `site-grid-energy` |
| Grid feed-in, total | `sg-total-export-energy` | calculated |
| Battery charged, total | `sg-total-charge-energy` | calculated |
| Battery discharged, total | `sg-total-battery-discharge-energy` | calculated |

- Current versions of evcc have no battery channels at the site, only at the things of the type _Battery_. Several batteries are added up; of their state of charge the mean is shown.
- Heat pumps and other heating devices in evcc are part of the home power, not of the car.
- Solar power together with grid or home power is enough to start. The energy counters are optional but make the history more accurate.
- The daily counters of Sungrow (`sg-daily-…`) are used where there is no total counter.
- If both bindings are in use, Sungrow delivers the values and evcc adds the charging power of the car. This can be changed with the setting _Source_.
- `power-actual` and `energy-today` of the Solar Forecast binding add the forecast.
- If several items are linked to the same channel, one of them is used: the one used so far, else one with a history, else one with a unit, else the first by name. The setup check lists the others. Choose the item in the settings if you prefer another one, for example if a link converts the value.
- An inverter supported by evcc but without a binding of its own can be used through evcc.

The link **Setup check** at the bottom of the page shows which item was found for each value.

## Configuration

All settings are optional. They are found under _Settings → Add-on Settings → Solar Energy Dashboard_ or through the link in the setup check.

| Setting | Parameter | Description | Default |
|---------|-----------|-------------|---------|
| Source | `source` | `auto`, `sungrow`, `evcc`, or `manual` to only use the items chosen below | `auto` |
| Persistence Service | `persistence` | Service the history is read from | default service of openHAB |
| Peak Power in kWp | `peakPower` | Size of the system, needed to recognise snow (experimental) | |
| Positive Grid Power Means | `gridSign` | `auto`, `import` or `export` (advanced) | `auto` |
| Positive Battery Power Means | `batterySign` | `auto`, `discharge`, `charge`, or `balance` to calculate the direction (advanced) | `auto` |
| Power Items | `pv`, `home`, `grid`, `battery`, `soc`, `car` | Items for power and state of charge | found automatically |
| Extras | `forecast`, `expected`, `light`, `temperature`, `cleanliness` | Forecast for today, power expected now, brightness, temperature, and a percentage that makes the modules look dusty below 98 % | |
| Colors | `color.light.*`, `color.dark.*` with `pv`, `home`, `grid`, `battery` | Colors for the light and the dark theme | |
| Evening Notification | `notification` | The solar energy of the day on your phone at sunset, see [below](#evening-notification) | `false` |
| Recipients | `notificationRecipients` | E-mail addresses of myopenHAB users, separated by commas; empty for everybody who uses this openHAB | |
| Total Counters | `pvTotal`, `directTotal`, `importTotal`, `exportTotal`, `chargeTotal`, `dischargeTotal` | Energy counters that never start again (advanced) | found automatically |
| Daily Counters | `pvDay`, `directDay`, `importDay`, `exportDay`, `chargeDay`, `dischargeDay` | Energy counters that start at zero every day (advanced) | found automatically |

An item chosen here takes precedence over the automatic detection.

### Textual Configuration

The settings can also be kept in a file `services/solarenergydashboard.cfg` in the configuration folder.
Settings from this file cannot be changed in the UI.

```text
org.openhab.solarenergydashboard:source=manual
org.openhab.solarenergydashboard:pv=Solar_Power
org.openhab.solarenergydashboard:grid=Meter_Power
org.openhab.solarenergydashboard:gridSign=export
org.openhab.solarenergydashboard:color.light.pv=#c8400a
```

### Signs

For items chosen by hand the add-on expects these signs. Use the settings above if yours differ.

| Value | Positive | Negative |
|-------|----------|----------|
| Grid power | import | feed-in |
| Battery power | discharging | charging |

Power without a unit is taken as W, energy as kWh and the state of charge as percent.

## Evening Notification

At sunset the add-on can send the solar energy of the day to your phone, together with the forecast and the share of the consumption you supplied yourself, as far as they are known. Tapping it opens the dashboard.

1. Install the _openHAB Cloud Connector_, link it to an account at [myopenHAB](https://myopenhab.org) and log in with this account in the openHAB app.
1. Switch on _Evening Notification_ in the settings of the add-on. It is off after the installation.
1. Enter the e-mail addresses of the _Recipients_ if not everybody who uses this openHAB should get it.

The sunset is calculated from the location in the regional settings of openHAB. Without a location, or where the sun does not set, the notification is sent at 20:00.
There is one notification a day. It is left out if openHAB starts more than 30 minutes after the sunset, if the solar energy is not known, and on the day you switch it on after the sunset.

## Full Example

`pv.items` for a Sungrow inverter with battery; replace `modbus:sungrow-inverter:bridge:inverter` by the UID of your thing:

```java
Number:Power         Solar_Power       "Solar"            { channel="modbus:sungrow-inverter:bridge:inverter:sg-overview#sg-total-dc-power" }
Number:Power         Home_Power        "Home"             { channel="modbus:sungrow-inverter:bridge:inverter:sg-load-information#sg-load-power" }
Number:Power         Export_Power      "Export"           { channel="modbus:sungrow-inverter:bridge:inverter:sg-grid-information#sg-export-power" }
Number:Power         Battery_Power     "Battery"          { channel="modbus:sungrow-inverter:bridge:inverter:sg-battery-information#sg-battery-power" }
Number:Dimensionless Battery_Level     "State of charge"  { channel="modbus:sungrow-inverter:bridge:inverter:sg-battery-information#sg-battery-level", unit="%" }

Number:Energy        Solar_Total       "Solar total"      { channel="modbus:sungrow-inverter:bridge:inverter:sg-overview#sg-total-pv-generation" }
Number:Energy        Direct_Total      "Direct total"     { channel="modbus:sungrow-inverter:bridge:inverter:sg-load-information#sg-total-direct-energy-consumption" }
Number:Energy        Import_Total      "Import total"     { channel="modbus:sungrow-inverter:bridge:inverter:sg-grid-information#sg-total-import-energy" }
Number:Energy        Export_Total      "Export total"     { channel="modbus:sungrow-inverter:bridge:inverter:sg-grid-information#sg-total-export-energy" }
Number:Energy        Charge_Total      "Charge total"     { channel="modbus:sungrow-inverter:bridge:inverter:sg-battery-information#sg-total-charge-energy" }
Number:Energy        Discharge_Total   "Discharge total"  { channel="modbus:sungrow-inverter:bridge:inverter:sg-battery-information#sg-total-battery-discharge-energy" }
```

`pv.items` for evcc; replace the thing UIDs by yours:

```java
Number:Power         Solar_Power       "Solar"            { channel="evcc:site:server:site:site-pv-power" }
Number:Power         Grid_Power        "Grid"             { channel="evcc:site:server:site:site-grid-power" }
Number:Power         Battery_Power     "Battery"          { channel="evcc:battery:server:store:battery-power" }
Number:Dimensionless Battery_Level     "State of charge"  { channel="evcc:battery:server:store:battery-soc", unit="%" }
Number:Energy        Solar_Total       "Solar total"      { channel="evcc:site:server:site:site-pv-energy" }
Number:Energy        Import_Total      "Import total"     { channel="evcc:site:server:site:site-grid-energy" }
Number:Power         Car_Power         "Car"              { channel="evcc:loadpoint:server:garage:loadpoint-charge-power" }
```

`rrd4j.persist`, if you configure persistence with files:

```java
Strategies {
    everyMinute : "0 * * * * ?"
}
Items {
    * : strategy = everyMinute, restoreOnStartup
}
```

## How It Works

The add-on consists of a web page and a small service inside openHAB. The browser only talks to your openHAB server. No data leaves your network unless you switch on the [evening notification](#evening-notification), whose text is delivered by the openHAB Cloud.

1. **Items:** The service looks up which items are linked to known channels, or takes the ones from the settings.
1. **Power:** Values are converted to common units and signs. What is missing follows from the energy balance `home = solar + grid + battery`. The direction of the Sungrow battery is also taken from this balance, because the sign it reports is not reliable on all models. evcc leaves charge points out of its home power, so home is calculated and includes the car.
1. **Energy of a day** comes from the best source available for each value:
   1. the growth of a total counter,
   1. the growth of a daily counter, wherever its reset happens,
   1. the stored power, added up over the day. Such values are marked with "≈".
1. **Gaps:** If a total counter has grown while nothing was recorded, the days before and after the gap keep what was measured on them. Only the rest is spread evenly over the days in between and marked with "≈". This also applies if the inverter was offline and openHAB kept storing its last value. Values that nobody recorded are shown as "–", not as zero. For a battery this applies as soon as it had stored values before, so the time before it was installed still counts as zero.
1. **Storage:** Closed days are kept by the add-on and not read again. They are only recalculated if other items or another persistence service are used.

Days begin and end at midnight in the time zone set in openHAB, even if the browser is in another one.

## Access

The page uses the login of the Main UI. If the _Implicit User Role_ is enabled in the API security settings of openHAB, which is the default, it can be viewed without logging in.
Otherwise log in to the Main UI first, using the same address.

## Page Parameters

These can be added to the address, for example `/solarenergydashboard/index.html?view=history&period=month`.

| Parameter | Values |
|-----------|--------|
| `view` | `live`, `history` |
| `period` | `day`, `week`, `month`, `year`, `total` |
| `date` | day in the period to show, such as `2026-06-21` |
| `theme` | `light`, `dark` |
| `lang` | `en`, `de` |
| `demo` | `1` shows sample data |

## Troubleshooting

| Problem | Solution |
|---------|----------|
| "No solar values found yet" | Link items to the channels named on the page, or choose them in the settings. |
| Live view works, history is empty | Check in the setup check that a persistence service is listed and that no item is marked "not stored". If they are, configure the persistence service under _Settings → Persistence_. |
| Import and feed-in, or charging and discharging, are swapped | Change _Positive Grid Power Means_ or _Positive Battery Power Means_ (advanced settings). |
| The state of charge is 100 times too small or too large | The unit of the item is wrong. Use `Number:Dimensionless` with the metadata `unit="%"`. |
| Sums are too small shortly after the installation | Older days are still being read; the page says so. |
| No notification in the evening | Look for a hint in the log. A notification sent by a rule has to arrive, too; if it does not, check the Cloud Connector and the app. |
| "Please log in to openHAB" although you are logged in | Use the same address (name or IP, and port) for the Main UI and the dashboard. |

For details in the log, enter this in the [openHAB console](https://www.openhab.org/docs/administration/console.html):

```text
log:set DEBUG org.openhab.ui.solarenergydashboard
```

## Limitations

- Tested with rrd4j. Other services that can be queried for a period, such as InfluxDB and JDBC, should work but have not been tried yet.
- Several inverters of the same kind are not added up; the one with the most linked items is used.
- rrd4j stores older values in coarser steps. If only daily counters are available, energy around their reset is then calculated from averages and may be off by a few tenths of a kWh a day.
- Curves need stored power values. A day can therefore have energy values but no curve.
- Recognising snow and clouds is experimental and only affects the picture of the house.

## Development

Build with JDK 21: `mvn verify`. Web tests with Node.js 22: `node --test web-test/*.mjs`.
`test-instance/oh.sh start sungrow` runs the add-on in a real openHAB in Docker with invented data.

Pull requests are built and tested on GitHub, limited to what the change can affect, including the add-on in a real openHAB: detection, energy compared with known values, login, settings page, embedding, and pictures of the page in both languages and themes. The pictures and logs are attached to the run. `test-instance/ci.sh <suite>` runs the same tests locally.

Solar Energy Dashboard is a community project and not affiliated with Sungrow or evcc.

## License

[Eclipse Public License 2.0](LICENSE). Copyright (c) 2026 Eric Bodden.
