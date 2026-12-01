# Enduring

Enduring is an Android app for daily inspirational excerpts and pictures.
Browse by date, search excerpts offline, or add a home-screen widget for
today’s entry. The bundled **Mindfulness** calendar includes an original
mindfulness prompt for every date and is available offline.

## Add a calendar

1. Open **Settings** and choose **Add calendar**.
2. Enter a short name and a direct HTTP(S) link to a JSON calendar.
3. Select the calendar you want to read.

Enduring checks calendars you add for updates daily when a connection is
available. Saved excerpts stay available offline. Pictures need a connection
unless a copy is already cached.

## Calendar format

For a calendar you publish, use a JSON object with a positive integer
`version` and an `entries` array. Each entry needs a `month` and a `day`, plus
an `excerpt`, an `image`, or both. The `image` field is a direct HTTP(S) link to
a picture. If there is also an excerpt, the picture appears behind the text.
An optional Markdown citation can include formatting and links.

```json
{
  "version": 1,
  "entries": [
    {
      "month": 1,
      "day": 1,
      "excerpt": "Begin with one step you can take today.",
      "image": "https://example.org/pictures/january-1.jpg",
      "citation": "*Sample calendar*"
    },
    {
      "month": 1,
      "day": 2,
      "image": "https://example.org/pictures/january-2.jpg"
    }
  ]
}
```

Publish the JSON at a direct HTTP(S) URL, such as a file on your website
or a raw file on a GitHub or GitLab branch. To publish an update, increase the
version and replace the file at the same URL. If you publish through releases,
share a download link that follows the latest release so people can keep
using the URL they saved.

Existing files that contain only the entries array still work. Enduring
updates saved entries when a date, excerpt, citation, or image URL changes.

Dates repeat each year. Use each month-and-day combination once. You can skip
dates. February 29 appears in leap years.

Requires Android 8 or later. [GPL-3.0-or-later](LICENSE)
