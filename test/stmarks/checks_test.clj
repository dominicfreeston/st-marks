(ns stmarks.checks-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [stmarks.checks :as checks]
            [stmarks.holidays :as holidays])
  (:import (java.time LocalDate)))

(def entries (holidays/read-entries))

(defn- replace-entry [pred f]
  (mapv #(if (pred %) (f %) %) entries))

(defn- reports? [data fragment]
  (some #(str/includes? % fragment) (checks/problems data)))

(deftest current-data-passes
  (is (empty? (checks/problems entries))))

(deftest bank-holidays-match-gov-uk
  ;; From https://www.gov.uk/bank-holidays.json (England and Wales).
  (let [expected {2026 ["2026-01-01" "2026-04-03" "2026-04-06" "2026-05-04" "2026-05-25"
                        "2026-08-31" "2026-12-25" "2026-12-28"]
                  2027 ["2027-01-01" "2027-03-26" "2027-03-29" "2027-05-03" "2027-05-31"
                        "2027-08-30" "2027-12-27" "2027-12-28"]
                  2028 ["2028-01-03" "2028-04-14" "2028-04-17" "2028-05-01" "2028-05-29"
                        "2028-08-28" "2028-12-25" "2028-12-26"]}]
    (doseq [[year dates] expected]
      (is (= (set (map #(LocalDate/parse %) dates)) (checks/bank-holidays year)) (str year)))))

(deftest catches-likely-mistakes
  (testing "holiday ending the day before a bank holiday (Easter 2028 ended on the Sunday)"
    (is (reports? (replace-entry #(= "2028-04-01" (:from %)) #(assoc % :to "2028-04-16"))
                  "it should end later")))
  (testing "holiday ending on a Friday, leaving the weekend out"
    (is (reports? (replace-entry #(= "2026-10-24" (:from %)) #(assoc % :to "2026-10-30"))
                  "it should end later")))
  (testing "holiday starting on a Sunday"
    (is (reports? (replace-entry #(= "2027-02-13" (:from %)) #(assoc % :from "2027-02-14"))
                  "it should start earlier")))
  (testing "closure day on a weekend"
    (is (reports? (replace-entry #(= "2027-07-23" (:date %)) #(assoc % :date "2027-07-24"))
                  "which is a weekend")))
  (testing "missing bank holiday"
    (is (reports? (remove #(= "2027-05-03" (:date %)) entries)
                  "Bank holiday Mon 3 May 2027 isn't covered")))
  (testing "overlapping entries"
    (is (reports? (conj entries {:kind :inset :date "2026-10-26"}) "overlaps")))
  (testing "early finish not on the last day of term"
    (is (reports? (replace-entry #(= "2026-12-18" (:date %)) #(assoc % :date "2026-12-17"))
                  "early finishes are on the last day of term"))
    (is (reports? (replace-entry #(= "2028-07-21" (:date %)) #(assoc % :date "2028-07-20"))
                  "early finishes are on the last day of term")))
  (testing "malformed entry"
    (is (reports? (conj entries {:kind :inset :date "2026-13-01"}) "not a YYYY-MM-DD date"))
    (is (reports? (conj entries {:kind :holday :date "2026-09-03"}) ":kind must be one of"))
    (is (reports? (conj entries {:kind :inset :from "2026-09-03" :to "2026-09-04"})
                  "only a :holiday can span several days"))))
