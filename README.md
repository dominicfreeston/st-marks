# St Mark's school holidays calendar

A subscribable `.ics` calendar of St Mark's Primary School (Ealing) holidays, INSET days, occasional days and early finishes, plus a landing page with one-click "add to calendar" links. Built with [babashka](https://babashka.org) and hosted on Netlify.

## Layout

- `data/holidays.edn`: the dates. Holidays run from the Saturday after the last day of term to the day before pupils (or staff) return.
- `static/`: the landing page and Netlify `_headers` (serves `.ics` as `text/calendar`), copied into `public/` as is.
- `src/stmarks/core.clj`: builds `public/st-marks-school-holidays.ics`.
- `src/stmarks/checks.clj`: checks the data before every build.

## Update the dates

1. Edit `data/holidays.edn`. Put the placeholder `:note` on the latest summer holiday until the following year's dates are known.
2. Add the new term-dates PDF link and the "last updated" date to `static/index.html`.
3. `bb build`, then deploy.

`bb build` (and `bb check` on its own) refuses to build if the data looks wrong:

- an INSET day, occasional day, early finish or single-day holiday on a weekend, or a closure day on a bank holiday
- a holiday that starts just after, or ends just before, a weekend or bank holiday (so it should be longer)
- overlapping entries
- a bank holiday not covered by any holiday or closure
- an early finish whose next weekday isn't a holiday or closure (early finishes are the last day of term)

Bank holidays are calculated, not looked up, so one-off extra ones (jubilees, coronations) aren't checked. `bb test` runs the tests for the checks.

Subscribers pick up changes on their app's next refresh.

## Deploy

Netlify runs `build.sh` (from `netlify.toml`), which installs babashka and runs `bb build`. Connect the site to this repo and every push deploys.
