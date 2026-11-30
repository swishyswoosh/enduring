# Enduring

Enduring is an Android app for reading a daily inspirational excerpt. Browse
by date, search your saved calendars offline, or add a home-screen widget for
today’s excerpt. The bundled **Daily Pause** calendar includes an original
mindfulness prompt for every date and is available offline.

## Add a calendar

1. Open **Settings** and choose **Add calendar**.
2. Enter a name and a direct HTTPS link to a JSON calendar.
3. Select the calendar you want to read. All Enduring widgets follow that selection.

Enduring checks saved calendars daily when a connection is available. Use
**Refresh now** to check sooner. The most recently imported entries stay
available offline.

## Calendar format

The file contains a JSON array. Each entry needs a month, day, and excerpt.
Add an optional Markdown citation with formatting and links.

```json
[
  {
    "month": 1,
    "day": 1,
    "excerpt": "Begin with one step you can take today.",
    "citation": "*Sample calendar*"
  }
]
```

Dates repeat each year. Use each month-and-day combination once. February 29
appears in leap years, and missing dates are empty.

## Widgets

Enduring offers 3 × 3, 3 × 5, 4 × 4, and 5 × 5 widgets. Tap the excerpt to
open it in the app or tap the speaker to hear it. Available sizes depend on
your launcher’s home-screen grid.

Requires Android 8 or later. [MIT License](LICENSE)
