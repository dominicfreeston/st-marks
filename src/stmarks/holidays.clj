(ns stmarks.holidays
  (:require [clojure.edn :as edn])
  (:import (java.time LocalDate)))

(def holidays-file "data/holidays.edn")

(def summaries
  {:inset "INSET day (school closed to pupils)"
   :occasional "Occasional day (school closed to pupils)"
   :early-finish "Early finish (school closes 1.30pm)"})

(defn read-entries []
  (edn/read-string (slurp holidays-file)))

(defn entry-range [{:keys [date from to]}]
  [(LocalDate/parse (or from date)) (LocalDate/parse (or to date))])

(defn- dates-in [[^LocalDate from ^LocalDate to]]
  (take-while #(not (.isAfter ^LocalDate % to)) (iterate #(.plusDays ^LocalDate % 1) from)))

(defn closure-dates
  "Every date pupils are off school according to the entries (early finishes excluded)."
  [entries]
  (into #{} (comp (remove #(= :early-finish (:kind %))) (mapcat (comp dates-in entry-range))) entries))

(defn dates-of-kind [entries kind]
  (into #{} (comp (filter #(= kind (:kind %))) (map (comp first entry-range))) entries))

(defn ->event [{:keys [kind name note] :as entry}]
  (let [[from to] (entry-range entry)
        ymd #(.format ^LocalDate % java.time.format.DateTimeFormatter/BASIC_ISO_DATE)]
    (if (= :early-finish kind)
      {:uid (str (ymd from) "-early-finish")
       :date from
       :times ["133000" "140000"]
       :summary (summaries :early-finish)
       :description "Last day of term"}
      {:uid (str (ymd from) "-" (ymd (.plusDays ^LocalDate to 1)))
       :from from
       :to to
       :summary (or name (summaries kind))
       :description note})))
