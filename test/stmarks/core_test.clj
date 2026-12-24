(ns stmarks.core-test
  (:require [clojure.test :refer [deftest is]]
            [stmarks.core :as core]
            [stmarks.key-dates :as kd])
  (:import (java.time LocalDate)))

(deftest cohort-feeds-never-disappear
  (let [this-year (kd/academic-year (LocalDate/now))]
    (is (= core/first-cohort (first (core/cohorts []))) "even with no holiday data left")
    (is (= (inc this-year) (last (core/cohorts []))) "up to this year's Nursery")
    (is (= 2029 (last (core/cohorts [{:kind :inset :date "2028-09-04"}])))
        "up to Nursery in the latest year the data covers")))
