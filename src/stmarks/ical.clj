(ns stmarks.ical
  (:require [clojure.string :as str])
  (:import (java.time LocalDate ZoneOffset ZonedDateTime)
           (java.time.format DateTimeFormatter)))

(def uid-domain "st-marks-holidays")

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

(defn- vevent
  "An event is {:uid :summary :description? :from :to} (all-day, inclusive LocalDates)
  or {:uid :summary :description? :date :times [\"HHmmss\" \"HHmmss\"]} (Europe/London)."
  [{:keys [uid summary description from to date times]} stamp]
  (concat ["BEGIN:VEVENT"
           (str "UID:" uid "@" uid-domain)
           (str "DTSTAMP:" stamp)]
          (if times
            [(str "DTSTART;TZID=Europe/London:" (ymd date) "T" (first times))
             (str "DTEND;TZID=Europe/London:" (ymd date) "T" (second times))]
            [(str "DTSTART;VALUE=DATE:" (ymd from))
             (str "DTEND;VALUE=DATE:" (ymd (.plusDays ^LocalDate to 1)))])
          [(str "SUMMARY:" (escape-text summary))]
          (when description [(str "DESCRIPTION:" (escape-text description))])
          (when-not times ["TRANSP:TRANSPARENT"])
          ["END:VEVENT"]))

(defn now-stamp []
  (.format (ZonedDateTime/now ZoneOffset/UTC)
           (DateTimeFormatter/ofPattern "yyyyMMdd'T'HHmmss'Z'")))

(defn calendar [calendar-name events stamp]
  (let [lines (concat ["BEGIN:VCALENDAR" "VERSION:2.0" "PRODID:-//st-marks-holidays//EN"
                       "CALSCALE:GREGORIAN" "METHOD:PUBLISH"
                       (str "X-WR-CALNAME:" (escape-text calendar-name))
                       "X-WR-TIMEZONE:Europe/London"
                       "REFRESH-INTERVAL;VALUE=DURATION:PT12H" "X-PUBLISHED-TTL:PT12H"]
                      vtimezone
                      (mapcat #(vevent % stamp) events)
                      ["END:VCALENDAR"])]
    (str (str/join "\r\n" (mapcat fold lines)) "\r\n")))
