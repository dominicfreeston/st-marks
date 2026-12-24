(ns stmarks.core-test
  (:require [clojure.test :refer [deftest is]]
            [stmarks.core :as core]
            [stmarks.holidays :as holidays]
            [stmarks.key-dates :as kd])
  (:import (java.time LocalDate)))

(deftest cohort-feeds-never-disappear
  (let [this-year (kd/academic-year (LocalDate/now))]
    (is (= core/first-cohort (first (core/cohorts []))) "even with no holiday data left")
    (is (= (inc this-year) (last (core/cohorts []))) "up to this year's Nursery")
    (is (= 2029 (last (core/cohorts [{:kind :inset :date "2028-09-04"}])))
        "up to Nursery in the latest year the data covers")))

(deftest page-data-for-the-landing-page
  (let [{:keys [summerStarts classNames]} (core/page-data (kd/read-classes) (holidays/read-entries) [2021])]
    (is (= ["2027-07-21" "2028-07-22"] summerStarts) "the day after each summer term's last day")
    (is (= ["Palmer" "Rigby"] (get-in (first classNames) [:byIndex "5"])))))

(deftest early-finishes-are-key-dates-not-holidays
  (let [entries (holidays/read-entries)
        key-dates [{:key ["2026-11-26" "Parents' evening"] :date "2026-11-26" :text "Parents' evening" :audience :all}
                   {:key ["2026-11-12" "Rigby Class Assembly"] :date "2026-11-12" :text "Rigby Class Assembly" :audience #{:year-5}}]
        by-name (into {} (map (fn [[feed events]] [(:name feed) events]))
                      (core/feeds entries key-dates [2021]))
        summaries #(set (map :summary (by-name %)))
        uids (mapcat #(map :uid %) (vals by-name))]
    (is (not-any? #(re-find #"Early finish" %) (summaries "St Mark's school holidays")))
    (is ((summaries "St Mark's key dates") "Early finish (school closes 1.30pm)"))
    (is ((summaries "St Mark's key dates") "Parents' evening"))
    (is (= #{"Rigby Class Assembly"} (summaries "St Mark's key dates (started Reception 2021)")))
    (is (apply distinct? uids) "no event is in two feeds")))
