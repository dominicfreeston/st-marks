# St Mark's sites

Two small sites for parents at St Mark's Primary School, Ealing, built with [babashka](https://babashka.org) and hosted on Netlify:

- [holidays.freeston.me](https://holidays.freeston.me): a subscribable `.ics` calendar of holidays, INSET days, occasional days and early finishes, with one-click "add to calendar" links.
- [lunch.freeston.me](https://lunch.freeston.me): what's for lunch on any school day.

## Layout

- `static/holidays/`, `static/lunch/`: each site's files, copied into `public/` as is. `static/holidays/_headers` serves `.ics` as `text/calendar`.
- `data/holidays.edn`: the holiday dates. Holidays run from the Saturday after the last day of term to the day before pupils (or staff) return.
- `src/stmarks/core.clj`: builds both sites, including `public/holidays/st-marks-school-holidays.ics`.
- `src/stmarks/checks.clj`: checks the holiday data before every build.

`bb build` writes `public/holidays/` and `public/lunch/`.

## Update the holiday dates

1. Edit `data/holidays.edn`. Put the placeholder `:note` on the latest summer holiday until the following year's dates are known.
2. Add the new term-dates PDF link and the "last updated" date to `static/holidays/index.html`.
3. `bb build`, then push.

Subscribers pick up changes on their app's next refresh.

`bb build` (and `bb check` on its own) refuses to build if the data looks wrong:

- an INSET day, occasional day, early finish or single-day holiday on a weekend, or a closure day on a bank holiday
- a holiday that starts just after, or ends just before, a weekend or bank holiday (so it should be longer)
- overlapping entries
- a bank holiday not covered by any holiday or closure
- an early finish whose next weekday isn't a holiday or closure (early finishes are the last day of term)

Bank holidays are calculated, not looked up, so one-off extra ones (jubilees, coronations) aren't checked. `bb test` runs the tests for the checks.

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

Every push deploys both.
