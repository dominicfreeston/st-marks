(ns stmarks.core
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [stmarks.checks :as checks]
            [clojure.string :as str])
  (:import (java.time LocalDate ZoneOffset ZonedDateTime)
           (java.time.format DateTimeFormatter)))

(def public-dir "public")
(def static-dir "static")
(def holidays-file "data/holidays.edn")
(def feed-path "holidays/st-marks-school-holidays.ics")
(def calendar-name "St Mark's school holidays")
(def uid-domain "st-marks-holidays")

(def summaries
  {:inset "INSET day (school closed to pupils)"
   :occasional "Occasional day (school closed to pupils)"
   :early-finish "Early finish (school closes 1.30pm)"})

(def vtimezone
  ["BEGIN:VTIMEZONE" "TZID:Europe/London"
   "BEGIN:DAYLIGHT" "TZOFFSETFROM:+0000" "TZOFFSETTO:+0100" "TZNAME:BST"
   "DTSTART:19700329T010000" "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU" "END:DAYLIGHT"
   "BEGIN:STANDARD" "TZOFFSETFROM:+0100" "TZOFFSETTO:+0000" "TZNAME:GMT"
   "DTSTART:19701025T020000" "RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU" "END:STANDARD"
   "END:VTIMEZONE"])

(defn ymd [^LocalDate d]
  (.format d DateTimeFormatter/BASIC_ISO_DATE))

(defn escape-text [s]
  (-> s
      (str/replace "\\" "\\\\")
      (str/replace ";" "\\;")
      (str/replace "," "\\,")
      (str/replace "\n" "\\n")))

(defn fold
  "RFC 5545 caps content lines at 75 octets; longer lines continue on lines starting with a space."
  [line]
  (loop [chars (seq line) current (StringBuilder.) octets 0 out []]
    (if-let [c (first chars)]
      (let [n (count (.getBytes (str c) "UTF-8"))]
        (if (> (+ octets n) 75)
          (recur chars (StringBuilder. " ") 1 (conj out (str current)))
          (recur (rest chars) (.append current c) (+ octets n) out)))
      (conj out (str current)))))

(defn all-day-event [{:keys [kind name date from to note]} stamp]
  (let [start (LocalDate/parse (or from date))
        end (.plusDays (LocalDate/parse (or to date)) 1)]
    (concat ["BEGIN:VEVENT"
             (str "UID:" (ymd start) "-" (ymd end) "@" uid-domain)
             (str "DTSTAMP:" stamp)
             (str "DTSTART;VALUE=DATE:" (ymd start))
             (str "DTEND;VALUE=DATE:" (ymd end))
             (str "SUMMARY:" (escape-text (or name (summaries kind))))]
            (when note [(str "DESCRIPTION:" (escape-text note))])
            ["TRANSP:TRANSPARENT" "END:VEVENT"])))

(defn early-finish-event [{:keys [date]} stamp]
  (let [d (ymd (LocalDate/parse date))]
    ["BEGIN:VEVENT"
     (str "UID:" d "-early-finish@" uid-domain)
     (str "DTSTAMP:" stamp)
     (str "DTSTART;TZID=Europe/London:" d "T133000")
     (str "DTEND;TZID=Europe/London:" d "T140000")
     (str "SUMMARY:" (escape-text (summaries :early-finish)))
     "DESCRIPTION:Last day of term"
     "END:VEVENT"]))

(defn calendar [entries stamp]
  (let [lines (concat ["BEGIN:VCALENDAR" "VERSION:2.0" "PRODID:-//st-marks-holidays//EN"
                       "CALSCALE:GREGORIAN" "METHOD:PUBLISH"
                       (str "X-WR-CALNAME:" (escape-text calendar-name))
                       "X-WR-TIMEZONE:Europe/London"
                       "REFRESH-INTERVAL;VALUE=DURATION:PT12H" "X-PUBLISHED-TTL:PT12H"]
                      vtimezone
                      (mapcat #(if (= :early-finish (:kind %))
                                 (early-finish-event % stamp)
                                 (all-day-event % stamp))
                              entries)
                      ["END:VCALENDAR"])]
    (str (str/join "\r\n" (mapcat fold lines)) "\r\n")))

(defn now-stamp []
  (.format (ZonedDateTime/now ZoneOffset/UTC)
           (DateTimeFormatter/ofPattern "yyyyMMdd'T'HHmmss'Z'")))

(defn read-entries []
  (edn/read-string (slurp holidays-file)))

(defn check!
  "Prints any problems with the holiday data and exits non-zero if there are some."
  [entries]
  (when-let [problems (seq (checks/problems entries))]
    (binding [*out* *err*]
      (println (str holidays-file " has " (count problems) " problem(s):"))
      (doseq [p problems] (println " -" p)))
    (System/exit 1)))

(defn -main [& _]
  (let [entries (read-entries)
        out (fs/path public-dir feed-path)]
    (check! entries)
    (fs/delete-tree public-dir)
    (fs/copy-tree static-dir public-dir)
    (spit (fs/file out) (calendar entries (now-stamp)))
    (println "wrote" (str out))))
