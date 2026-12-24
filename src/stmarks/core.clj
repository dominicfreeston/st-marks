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
(def page-data-placeholder #"(?s)(<script type=\"application/json\" id=\"page-data\">).*?(</script>)")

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
  [holiday-entries overrides key-date-entries classes-by-year]
  (let [problems (concat (map #(str holidays/holidays-file ": " %) (checks/problems holiday-entries))
                         (map #(str kd/overrides-file ": " %) (kd/override-problems overrides))
                         (kd/classes-problems classes-by-year))]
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

(defn page-data
  "What the landing page's script needs to map a child's year to a cohort feed."
  [classes-by-year holiday-entries cohorts]
  {:cohorts cohorts
   :yearGroups (for [yg kd/year-groups] {:label (kd/year-group-labels yg) :index (kd/year-index yg)})
   :classNames (for [[from classes] (sort classes-by-year)]
                 {:from from
                  :byIndex (into {} (map (fn [[yg names]] [(str (kd/year-index yg)) names])) classes)})
   ;; From the day after the summer term ends, parents think in terms of the coming school year.
   :summerStarts (for [{:keys [kind date]} holiday-entries
                       :let [d (when (= :early-finish kind) (LocalDate/parse date))]
                       :when (and d (= 7 (.getMonthValue d)))]
                   (str (.plusDays d 1)))})

(defn- write! [path content]
  (let [out (fs/path public-dir path)]
    (fs/create-dirs (fs/parent out))
    (spit (fs/file out) content)))

(defn inject-page-data [html data-json]
  (when-not (re-find page-data-placeholder html)
    (throw (ex-info (str holidays-page " is missing its page-data script tag") {})))
  (str/replace html page-data-placeholder
               (fn [[_ open close]] (str open (str/replace data-json "</" "<\\/") close))))

(defn feeds
  "Pairs of [feed events]. No event is in more than one feed. Early finishes come from
  the term dates but go with the key dates, alongside the school's other early closures."
  [holiday-entries key-dates cohorts]
  (let [early-finish? #(= :early-finish (:kind %))]
    (concat [[holidays-feed (map holidays/->event (remove early-finish? holiday-entries))]
             [key-dates-feed (concat (map holidays/->event (filter early-finish? holiday-entries))
                                     (map kd/->event (filter #(= :all (:audience %)) key-dates)))]]
            (for [c cohorts]
              [(cohort-feed c) (map kd/->event (filter #(kd/for-cohort? % c) key-dates))]))))

(defn -main [& _]
  (let [holiday-entries (holidays/read-entries)
        overrides (kd/read-overrides)
        {key-date-entries :entries} (kd/read-data)
        classes-by-year (kd/read-classes)
        _ (check! holiday-entries overrides key-date-entries classes-by-year)
        ctx (kd/context classes-by-year holiday-entries)
        key-dates (->> key-date-entries
                       (map #(kd/resolve-entry ctx overrides %))
                       (remove :skip))
        stamp (ical/now-stamp)
        cohorts (cohorts holiday-entries)
        page (inject-page-data (slurp (fs/file static-dir holidays-page))
                               (json/generate-string (page-data classes-by-year holiday-entries cohorts)))
        all-feeds (feeds holiday-entries key-dates cohorts)]
    (fs/delete-tree public-dir)
    (fs/copy-tree static-dir public-dir)
    (doseq [[{:keys [file name]} events] all-feeds]
      (write! file (ical/calendar name events stamp)))
    (write! holidays-page page)
    (println "wrote" (count all-feeds) "feeds with" (count key-dates) "key dates")))
