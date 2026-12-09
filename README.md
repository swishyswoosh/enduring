# Enduring

Enduring is an Android app for daily excerpts and pictures. Browse by date, search excerpts, or add a home-screen widget for today’s entry.

<p>
  <img src="docs/screenshots/mindfulness-calendar.png" alt="Enduring showing a Mindfulness prompt" width="360">
  <img src="docs/screenshots/settings.png" alt="Enduring Settings showing calendars, themes, and About" width="360">
</p>

## Add a calendar

Open **Settings**, choose **Add calendar**, and pick a calendar from the list.

For a custom calendar, choose **Add by URL** and enter a short name and a direct HTTP(S) link to a JSON calendar.

Select the calendar you want to use.

Enduring checks calendars you add for updates daily.

[JSON calendar format](docs/calendar-format.md)

Requires Android 8 or later. [GPL-3.0-or-later](LICENSE)

## Privacy

Enduring works without *any* account, ads, tracking, or analytics. Your saved calendars and settings are stored on your device, and searches run offline.

Enduring connects to calendar and picture hosts to load and refresh content. Those services can see the requests sent to them. Any HTTP requests specified by a calendar entry are unencrypted.

The QR scanner processes camera images on your device. Read Aloud sends excerpt text to your Android text-to-speech engine. Depending on your phone settings, your selected engine may process the text online.
