# JSON calendar format

An Enduring calendar is a UTF-8 JSON file at a direct HTTP(S) URL. Use an
object with a positive integer `version` and an `entries` array. You can add
`description` alongside them as a short plain-text summary of the calendar.
A file containing just the entries array also works.

## Entry fields

| Field | What it does |
| --- | --- |
| `month` and `day` | Choose when the entry appears. Use whole numbers and a valid month and day. Dates repeat every year, and February 29 appears in leap years. |
| `excerpt` | Shows text in the reader and widget. The text is searchable offline. |
| `image` | Shows a picture from a direct HTTP(S) link. With an excerpt, the picture appears behind the text. |
| `citation` | Adds an optional citation beneath the excerpt or picture in the reader. Markdown supports emphasis, inline code, and HTTP(S) links. |

To display an entry, include nonblank `excerpt` text, an `image` URL, or both.
An entry with only a citation is skipped, leaving that day empty.
Use each month and day combination once. A calendar can skip
dates and can contain up to 366 entries. The JSON file can be up to 2 MB.
Use each field name once. An excerpt can contain up to 32,768 characters
and a citation up to 4,096.

## Pictures

Use a public HTTP(S) image link up to 4,096 characters long. Enduring can
display JPEG, PNG, still WebP, and the first frame of a GIF. Each picture
can be up to 8 MiB, with a maximum of 8,192 pixels on either side and
16,777,216 pixels in total.

For pictures over four megapixels, use a baseline JPEG or a noninterlaced
PNG. Progressive JPEGs and some other encodings need more memory to open.
Lossless WebP and WebP with compressed transparency require the Android
security patch dated October 6, 2023, or later. If a backdrop cannot
load, the excerpt still appears.

## Example

```json
{
  "version": 1,
  "description": "Brief prompts and pictures for an everyday pause.",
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
