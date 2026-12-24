(ns stmarks.checks
  "Sanity checks on data/holidays.edn, run before every build.
  Mistyped dates in the source PDFs usually land on the wrong weekday or leave
  a holiday ending just before a weekend or bank holiday; these checks catch both."
  (:import (java.time DayOfWeek LocalDate)
           (java.time.format DateTimeFormatter DateTimeParseException)
           (java.time.temporal TemporalAdjusters)
           (java.util Locale)))

(def kinds #{:holiday :inset :occasional :early-finish})

(defn weekend? [^LocalDate d]
  (contains? #{DayOfWeek/SATURDAY DayOfWeek/SUNDAY} (.getDayOfWeek d)))

(defn- next-day [^LocalDate d] (.plusDays d 1))
(defn- prev-day [^LocalDate d] (.minusDays d 1))

(defn easter-sunday
  "Anonymous Gregorian algorithm (Meeus/Jones/Butcher)."
  [year]
  (let [a (mod year 19)
        b (quot year 100)
        c (mod year 100)
        d (quot b 4)
        e (mod b 4)
        f (quot (+ b 8) 25)
        g (quot (+ (- b f) 1) 3)
        h (mod (+ (* 19 a) (- b d g) 15) 30)
        i (quot c 4)
        k (mod c 4)
        l (mod (- (+ 32 (* 2 e) (* 2 i)) h k) 7)
        m (quot (+ a (* 11 h) (* 22 l)) 451)
        n (+ h l (* -7 m) 114)]
    (LocalDate/of (int year) (int (quot n 31)) (int (inc (mod n 31))))))

(defn- with-substitutes
  "Bank holidays falling at a weekend move to the next weekday not already a bank holiday."
  [dates]
  (reduce (fn [taken d]
            (conj taken (->> (iterate next-day d)
                             (remove #(or (weekend? %) (taken %)))
                             first)))
          (set (remove weekend? dates))
          (filter weekend? dates)))

(defn bank-holidays
  "England and Wales bank holidays for a year. One-off extra holidays (jubilees,
  coronations) and moved ones (e.g. VE Day 2020) are not included."
  [year]
  (let [easter (easter-sunday year)
        monday (fn [month adjuster]
                 (.with (LocalDate/of (int year) (int month) 1) (adjuster DayOfWeek/MONDAY)))
        first-in #(TemporalAdjusters/firstInMonth %)
        last-in #(TemporalAdjusters/lastInMonth %)]
    (into (with-substitutes [(LocalDate/of (int year) 1 1)])
          (concat [(.minusDays easter 2)
                   (.plusDays easter 1)
                   (monday 5 first-in)
                   (monday 5 last-in)
                   (monday 8 last-in)]
                  (with-substitutes [(LocalDate/of (int year) 12 25)
                                     (LocalDate/of (int year) 12 26)])))))

(def ^:private day-format (DateTimeFormatter/ofPattern "EEE d MMM yyyy" Locale/UK))

(defn- fmt [^LocalDate d] (.format d day-format))

(defn- parse-date [s]
  (try (LocalDate/parse s) (catch DateTimeParseException _ nil)))

(defn entry-range [{:keys [date from to]}]
  [(LocalDate/parse (or from date)) (LocalDate/parse (or to date))])

(defn- label [{:keys [kind name date from to]}]
  (str (or name (clojure.core/name kind)) " (" (or date (str from " to " to)) ")"))

(defn- schema-problems [{:keys [kind name date from to] :as entry}]
  (let [lbl (pr-str entry)]
    (cond
      (not (kinds kind)) [(str lbl ": :kind must be one of " (sort kinds))]
      (and (= :holiday kind) (not name)) [(str lbl ": a :holiday needs a :name")]
      (not= (some? date) (not (or from to))) [(str lbl ": needs either :date, or :from and :to")]
      (and (or from to) (not (and from to))) [(str lbl ": needs both :from and :to")]
      (and (or from to) (not= :holiday kind)) [(str lbl ": only a :holiday can span several days")]
      :else
      (let [bad (remove parse-date (keep identity [date from to]))]
        (cond
          (seq bad) [(str lbl ": not a YYYY-MM-DD date: " (first bad))]
          (and from (.isAfter (LocalDate/parse from) (LocalDate/parse to)))
          [(str lbl ": :from is after :to")])))))

(defn- covers? [entry ^LocalDate d]
  (let [[s e] (entry-range entry)]
    (not (or (.isBefore d s) (.isAfter d e)))))

(defn- closed-on? [entries d]
  (some #(and (not= :early-finish (:kind %)) (covers? % d)) entries))

(defn problems
  "Returns a seq of human-readable problems with the holiday entries, empty when they look right."
  [entries]
  (let [schema (mapcat schema-problems entries)]
    (if (seq schema)
      schema
      (let [ranges (map entry-range entries)
            span-start (reduce #(if (.isBefore ^LocalDate %2 %1) %2 %1) (map first ranges))
            span-end (reduce #(if (.isAfter ^LocalDate %2 %1) %2 %1) (map second ranges))
            bank (into #{} (mapcat bank-holidays) (range (.getYear span-start) (inc (.getYear span-end))))
            off-anyway? #(or (weekend? %) (bank %))]
        (concat
         (for [{:keys [date] :as e} entries
               :when date
               :let [d (LocalDate/parse date)]
               :when (weekend? d)]
           (str (label e) " falls on " (fmt d) ", which is a weekend"))

         (for [{:keys [kind date] :as e} entries
               :when (and date (not= :holiday kind))
               :let [d (LocalDate/parse date)]
               :when (bank d)]
           (str (label e) " falls on " (fmt d) ", which is a bank holiday"))

         (for [{:keys [from to] :as e} entries
               :when from
               :let [before (prev-day (LocalDate/parse from))
                     after (next-day (LocalDate/parse to))]
               msg [(when (off-anyway? before)
                      (str (label e) " starts the day after " (fmt before)
                           ", which is a weekend or bank holiday; it should start earlier"))
                    (when (off-anyway? after)
                      (str (label e) " ends the day before " (fmt after)
                           ", which is a weekend or bank holiday; it should end later"))]
               :when msg]
           msg)

         (for [[a b] (partition 2 1 (sort-by (comp first entry-range) entries))
               :when (not (.isAfter ^LocalDate (first (entry-range b)) (second (entry-range a))))]
           (str (label a) " overlaps " (label b)))

         (for [d (sort bank)
               :when (and (not (.isBefore d span-start)) (not (.isAfter d span-end))
                          (not (closed-on? entries d)))]
           (str "Bank holiday " (fmt d) " isn't covered by any holiday or closure"))

         (for [{:keys [kind date] :as e} entries
               :when (= :early-finish kind)
               :let [after (->> (iterate next-day (LocalDate/parse date))
                                rest
                                (remove off-anyway?)
                                first)]
               :when (not (closed-on? entries after))]
           (str (label e) ": early finishes are on the last day of term, but the next weekday, "
                (fmt after) ", isn't a holiday or closure day")))))))
