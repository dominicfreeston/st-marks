(ns stmarks.core
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.string :as str]
            [stmarks.checks :as checks]
            [stmarks.holidays :as holidays]
            [stmarks.ical :as ical]
            [stmarks.key-dates :as kd])
  (:import (java.time LocalDate ZoneId)))

(def public-dir "public")
(def static-dir "static")
(def holidays-page "holidays/index.html")
(def classes-placeholder #"(?s)(<script type=\"application/json\" id=\"classes\">).*?(</script>)")

(def holidays-feed {:file "holidays/st-marks-school-holidays.ics" :name "St Mark's school holidays"})
(def key-dates-feed {:file "holidays/st-marks-key-dates.ics" :name "St Mark's key dates"})

(defn cohort-feed
  "Only that year group's key dates, so a family adds one per child without duplicates."
  [cohort]
  {:file (str "holidays/st-marks-key-dates-started-reception-" cohort ".ics")
   :name (str "St Mark's key dates (started Reception " cohort ")")})

;; Year 6 in 2026-27, the first year published. Subscribers' feeds must never disappear,
;; so cohorts are only ever added, even after the data for their years is gone.
(def first-cohort 2020)

(defn check!
  "Prints any problems with the data and exits non-zero if there are some.
  Overrides that no longer match an entry only warn: they mustn't block a deploy."
  [holiday-entries overrides key-date-entries]
  (let [problems (concat (map #(str holidays/holidays-file ": " %) (checks/problems holiday-entries))
                         (map #(str kd/overrides-file ": " %) (kd/override-problems overrides)))]
    (binding [*out* *err*]
      (doseq [k (kd/orphaned-overrides overrides key-date-entries)]
        (println "warning:" kd/overrides-file (pr-str k) "doesn't match any key date"))
      (when (seq problems)
        (println (count problems) "problem(s) with the data:")
        (doseq [p problems] (println " -" p))
        (System/exit 1)))))

(defn- today [] (LocalDate/now (ZoneId/of "Europe/London")))

(defn cohorts
  "Every cohort from first-cohort up to the one in Nursery in the latest academic year
  the data covers (or this one)."
  [holiday-entries]
  (let [years (map kd/academic-year
                   (cons (today) (mapcat holidays/entry-range holiday-entries)))]
    (range first-cohort (+ (apply max years) 2))))

(defn class-list [classes cohorts]
  {:cohorts cohorts
   :yearGroups (for [yg kd/year-groups]
                 {:label (kd/year-group-labels yg)
                  :index (kd/year-index yg)
                  :classes (get classes yg [])})})

(defn- write! [path content]
  (let [out (fs/path public-dir path)]
    (fs/create-dirs (fs/parent out))
    (spit (fs/file out) content)))

(defn inject-classes [html class-json]
  (when-not (re-find classes-placeholder html)
    (throw (ex-info (str holidays-page " is missing its classes script tag") {})))
  (str/replace html classes-placeholder
               (fn [[_ open close]] (str open (str/replace class-json "</" "<\\/") close))))

(defn -main [& _]
  (let [holiday-entries (holidays/read-entries)
        overrides (kd/read-overrides)
        {key-date-entries :entries} (kd/read-data)
        _ (check! holiday-entries overrides key-date-entries)
        ctx (kd/context (kd/read-classes) holiday-entries)
        key-dates (->> key-date-entries
                       (map #(kd/resolve-entry ctx overrides %))
                       (remove :skip))
        stamp (ical/now-stamp)
        cohorts (cohorts holiday-entries)
        page (inject-classes (slurp (fs/file static-dir holidays-page))
                             (json/generate-string (class-list (kd/read-classes) cohorts)))
        feeds (concat [[holidays-feed (map holidays/->event holiday-entries)]
                       [key-dates-feed (map kd/->event (filter #(= :all (:audience %)) key-dates))]]
                      (for [c cohorts]
                        [(cohort-feed c) (map kd/->event (filter #(kd/for-cohort? % c) key-dates))]))]
    (fs/delete-tree public-dir)
    (fs/copy-tree static-dir public-dir)
    (doseq [[{:keys [file name]} events] feeds]
      (write! file (ical/calendar name events stamp)))
    (write! holidays-page page)
    (println "wrote" (count feeds) "feeds with" (count key-dates) "key dates")))
