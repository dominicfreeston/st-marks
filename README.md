# St Mark's school holidays calendar

A subscribable `.ics` calendar of St Mark's Primary School (Ealing) holidays, INSET days, occasional days and early finishes, plus a landing page with one-click "add to calendar" links. Built with [babashka](https://babashka.org) and hosted on Netlify.

## Layout

- `data/holidays.edn`: the dates. Holidays run from the Saturday after the last day of term to the day before pupils (or staff) return.
- `static/`: the landing page and Netlify `_headers` (serves `.ics` as `text/calendar`), copied into `public/` as is.
- `src/stmarks/core.clj`: builds `public/st-marks-school-holidays.ics`.

## Update the dates

1. Edit `data/holidays.edn`. Put the placeholder `:note` on the latest summer holiday until the following year's dates are known.
2. Add the new term-dates PDF link and the "last updated" date to `static/index.html`.
3. `bb build`, then deploy.

Subscribers pick up changes on their app's next refresh.

## Deploy

Netlify runs `build.sh` (from `netlify.toml`), which installs babashka and runs `bb build`. Connect the site to this repo and every push deploys.
