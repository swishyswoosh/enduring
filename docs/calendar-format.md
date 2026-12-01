# JSON calendar format

An Enduring calendar is a UTF-8 JSON file at a direct HTTP(S) URL. Use an
object with a positive integer `version` and an `entries` array. A file
containing just the entries array also works.

## Entry fields

| Field | What it does |
| --- | --- |
| `month` and `day` | Choose when the entry appears. Use whole numbers and a valid month and day. Dates repeat every year, and February 29 appears in leap years. |
| `excerpt` | Shows text in the reader and widget. The text is searchable offline. |
| `image` | Shows a picture from a direct HTTP(S) link. With an excerpt, the picture appears behind the text. With only an image, the entry shows the picture by itself. |
| `citation` | Adds an optional citation beneath the excerpt in the reader. Markdown supports emphasis, inline code, and HTTP(S) links. |

Every entry needs either nonblank `excerpt` text or an `image` URL. You can
include both. Use each month and day combination once. A calendar can skip
dates and can contain up to 366 entries. The JSON file can be up to 2 MB.

## Example

```json
{
  "version": 1,
  "entries": [
    {
      "month": 1,
      "day": 1,
      "excerpt": "Begin with one step you can take today."
    },
    {
      "month": 1,
      "day": 2,
      "image": "https://example.org/pictures/january-2.jpg"
    },
    {
      "month": 1,
      "day": 3,
      "excerpt": "Give yourself a moment to notice where you are.",
      "image": "https://example.org/pictures/january-3.jpg",
      "citation": "[Field notes](https://example.org/field-notes)"
    }
  ]
}
```

Replace the example image links with direct links to your images.

## Updating a calendar

Increase `version` and replace the JSON file at the same URL. Enduring checks
added calendars daily when a connection is available. If a check fails, the
last saved excerpts remain available. Pictures need a connection due to prohibitive additional sizes required to store them locally in the app.
