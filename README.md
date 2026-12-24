# St Mark's sites

Two small sites for parents at St Mark's Primary School, Ealing, built with [babashka](https://babashka.org) and hosted on Netlify:

- [holidays.freeston.me](https://holidays.freeston.me): subscribable `.ics` calendars of holidays and closures, whole-school key dates, and key dates per year group, with one-click "add to calendar" links.
- [lunch.freeston.me](https://lunch.freeston.me): what's for lunch on any school day.

## Layout

- `static/holidays/`, `static/lunch/`: each site's files, copied into `public/`. `static/holidays/_headers` serves `.ics` as `text/calendar`; the build fills the `page-data` script tag in `static/holidays/index.html`.
- `data/holidays.edn`: the term dates. Holidays run from the Saturday after the last day of term to the day before pupils (or staff) return. Its `:early-finish` entries (last days of term) go in the key dates calendar, not the holidays one.
- `data/key-dates.edn`: entries scraped from the school's [key dates page](https://www.st-marks.ealing.sch.uk/news-letters-dates/key-dates/), each with who it's for. Written by `bb scrape`; you can correct an entry by hand (fields explained at the top of the file).
- `data/classes.edn`: class names by year group, keyed by school year. Each entry applies until a later one.
- `certs/`: the intermediate certificate that issued the school's site certificate. The server sends a stale one instead, so `bb scrape` trusts this alongside the default roots. If the school renews under a different intermediate and doesn't fix its chain, the scrape fails; download the new one from the "CA Issuers" URL in the site's certificate.
- `src/stmarks/`: `core.clj` builds everything, `checks.clj` checks the holiday data, `key_dates.clj` parses and classifies key dates, `scrape.clj` fetches them.

## Tasks

| Command | Does |
|---|---|
| `bb build` | checks the data, then writes `public/holidays/` and `public/lunch/` |
| `bb check` | the checks on their own |
| `bb scrape [--report FILE]` | fetches the key dates page into `data/key-dates.edn`; `--report` writes an issue body for anything that needs checking |
| `bb test` | runs the tests |

## Calendars

All in `public/holidays/`:

| File | Contents |
|---|---|
| `st-marks-school-holidays.ics` | holidays and days the school is closed |
| `st-marks-key-dates.ics` | key dates for the whole school, including every early closure |
| `st-marks-key-dates-started-reception-YYYY.ics` | key dates for the year group that started Reception in September YYYY (both classes) |

The feeds don't overlap, so a family subscribes to the first two and one cohort feed per child. A cohort's feed follows the children up the school, so parents never resubscribe; the landing page turns "my child is in Year 5" into the right cohort for the current school year. From the day after the summer term ends until 1 September, it asks which year the child is going into instead, and maps that to the coming school year. An event for several year groups (say "Years 3 – 4") appears in each of those cohorts' feeds; Reception to Year 6 together counts as whole-school.

Feeds are built for every cohort from `first-cohort` (2020) in `src/stmarks/core.clj` onwards, so a subscribed feed never disappears, even after its children leave or old years are removed from `data/holidays.edn`.

## Key dates

A GitHub Actions workflow (`.github/workflows/refresh-key-dates.yml`) runs `bb scrape` every morning, commits any changes (which redeploys both sites) and opens an issue listing new entries the rules weren't sure about, rows it couldn't read, and entries the school removed.

How entries are handled:

- **Years.** The page shows no years. It keeps a month or two of past entries and otherwise looks ahead, so each date gets the first matching year no more than 120 days before the scrape. Dates that come out more than 6 months ahead are flagged, in case they're stale rows read as next year's.
- **Who it's for.** Year groups ("Year 5", "Y6", "Years R – 6", "Nursery", "Reception") and class names from `data/classes.edn` (for the school year of the entry) decide the audience. Entries mentioning "whole school", "rest of school" or the PSA, covering Reception to Year 6, or naming no year group at all, are for everyone.
- **Duplicates.** Training days, first and last days of term are skipped when `data/holidays.edn` already has them. If it doesn't, they're published for everyone and flagged.
- **Flagged.** An unknown "X Class", a year and class that don't match, or a weekend date is still published, and listed in the issue. Rows whose date can't be read are left out and listed too.
- **Tagged once.** Each entry's audience is worked out when it's first scraped and stored with it. The scraper never changes an existing entry, so hand edits stay; rule changes only affect entries still to come.
- **History.** Entries stay once their date scrolls off the page. An entry that disappears while its date is still within the page's range was cancelled or reworded, so it's removed and listed in the issue. A reworded entry comes back as a new one, without any hand edits.

To fix an entry, edit it in `data/key-dates.edn` (on GitHub is fine): change `:audience`, replace it with `:skip "reason"`, or add `:title`, `:event-date` or `:event-to`. Leave `:date` and `:text` alone; they identify the entry on the page. If the same mistake will recur, also change the rules in `src/stmarks/key_dates.clj`.

Each September, check the class names on the school's [year group pages](https://www.st-marks.ealing.sch.uk/year-groups/). If any have changed, add an entry for the new school year to `data/classes.edn`, as early as you know the names: it's used for that year's entries even when they're listed before September.

Scheduled GitHub workflows are paused after 60 days without a commit, which can happen over the summer. GitHub emails a warning first; re-enable the workflow from the Actions tab.

## Update the holiday dates

1. Edit `data/holidays.edn`. Put the placeholder `:note` on the latest summer holiday until the following year's dates are known.
2. Add the new term-dates PDF link and the "Term dates last updated" date to `static/holidays/index.html`.
3. `bb build`, then push.

Subscribers pick up changes on their app's next refresh.

`bb build` (and `bb check`) refuses to build if the holiday data looks wrong:

- an INSET day, occasional day, early finish or single-day holiday on a weekend, or a closure day on a bank holiday
- a holiday that starts just after, or ends just before, a weekend or bank holiday (so it should be longer)
- overlapping entries
- a bank holiday not covered by any holiday or closure
- an early finish whose next weekday isn't a holiday or closure (early finishes are the last day of term)

Bank holidays are calculated, not looked up, so one-off extra ones (jubilees, coronations) aren't checked. It also refuses malformed entries in `data/key-dates.edn` and `data/classes.edn`.

## Update the lunch menu

In `static/lunch/index.html`:

1. Replace the JSON in the `menu-data` script tag with the new menu (`validFrom`, `validTo`, and the weeks with their `weeksCommencing` Mondays).
2. Update the "Data last updated" date and the menu link and date range in the disclaimer.
3. Push.

## Deploy

Both Netlify sites are linked to this repo and run `build.sh` (set in `netlify.toml`), which installs babashka and runs `bb build`. Each site's publish directory is set in its Netlify settings (Site configuration → Build & deploy → Build settings):

| Site | Publish directory |
|---|---|
| holidays.freeston.me | `public/holidays` |
| lunch.freeston.me | `public/lunch` |

Netlify runs `ignore.sh` (also set in `netlify.toml`) before each build, so a push only deploys the site it affects: lunch.freeston.me when `static/lunch/` or the build tooling changes, the calendars site for anything else. It tells the sites apart by their main domain (`$URL`), so keep "lunch" and "calendars" (or "holidays") in them; any other domain always builds. Each build log shows which rule `ignore.sh` applied.
