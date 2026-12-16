# Enduring

Enduring is an Android app for daily excerpts and pictures. Browse by date, search excerpts, or add a home-screen widget for today’s entry.

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22app.enduring%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fswishyswoosh%2Fenduring%22%2C%22author%22%3A%22swishyswoosh%22%2C%22name%22%3A%22Enduring%22%2C%22additionalSettings%22%3A%22%7B%7D%22%7D"><img src="docs/obtainium-badge.png" alt="Get it on Obtainium" width="200"></a>

<pre><picture><source media="(min-width: 768px) and (pointer: fine)" srcset="https://media.githubusercontent.com/media/swishyswoosh/enduring/main/docs/screenshots/mindfulness-calendar.png 3x"><source media="(max-width: 767px), (pointer: coarse)" srcset="https://media.githubusercontent.com/media/swishyswoosh/enduring/main/docs/screenshots/mindfulness-calendar.png 3.375x"><img src="https://media.githubusercontent.com/media/swishyswoosh/enduring/main/docs/screenshots/mindfulness-calendar.png" alt="Enduring showing a Mindfulness prompt"></picture> <picture><source media="(min-width: 768px) and (pointer: fine)" srcset="https://raw.githubusercontent.com/swishyswoosh/enduring/main/docs/screenshots/settings.png 3x"><source media="(max-width: 767px), (pointer: coarse)" srcset="https://raw.githubusercontent.com/swishyswoosh/enduring/main/docs/screenshots/settings.png 3.375x"><img src="docs/screenshots/settings.png" alt="Enduring Settings showing calendars, themes, and About"></picture></pre>

## Add a calendar

1. Open **Settings**, choose **Add calendar**, and add the url to the calendar you wish to add.  Some examples are available [here](https://github.com/swishyswoosh/enduring-calendars/).
2. For a custom calendar, choose **Add by URL** and enter a short name and a direct HTTP(S) link to a JSON calendar.
3. Select the calendar you want to use.

Enduring checks calendars you add for updates daily.

For custom perpetual calendars, see the format specification: [JSON calendar format](docs/calendar-format.md)

## Privacy

Enduring works without *any* account, ads, tracking, or analytics. Your saved calendars and settings are stored on your device, and searches run offline.

Enduring connects to calendar and picture hosts to load and refresh content. Those services can see the requests sent to them. Any HTTP requests specified by a calendar entry are unencrypted.

The QR scanner processes camera images on your device. Read Aloud sends excerpt text to your Android text-to-speech engine. Depending on your phone settings, your selected engine may process the text online.

## License

[GPL-3.0-or-later](LICENSE)
