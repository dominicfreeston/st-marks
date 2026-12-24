(ns stmarks.key-dates
  "Parses the school's key dates page, works out who each new entry is for, and merges
  each scrape into data/key-dates.edn. Everything here is pure; stmarks.scrape does the IO."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [stmarks.holidays :as holidays])
  (:import (java.time DayOfWeek LocalDate Month)
           (java.time.format DateTimeFormatter)
           (java.time.temporal ChronoUnit)
           (java.util Locale)))

(def page-url "https://www.st-marks.ealing.sch.uk/news-letters-dates/key-dates/")
(def data-file "data/key-dates.edn")
(def classes-file "data/classes.edn")

(def year-groups [:nursery :reception :year-1 :year-2 :year-3 :year-4 :year-5 :year-6])
(def year-index (zipmap year-groups (range -1 7)))
(def index->year-group (zipmap (range -1 7) year-groups))

(def year-group-labels
  {:nursery "Nursery" :reception "Reception" :year-1 "Year 1" :year-2 "Year 2" :year-3 "Year 3"
   :year-4 "Year 4" :year-5 "Year 5" :year-6 "Year 6"})

(defn read-data []
  (edn/read-string (slurp data-file)))

(defn read-classes []
  (edn/read-string (slurp classes-file)))

(defn academic-year
  "The year the school year containing d started (school years start on 1 September)."
  [^LocalDate d]
  (if (>= (.getMonthValue d) 9) (.getYear d) (dec (.getYear d))))

(defn- parse-date [s]
  (try (LocalDate/parse s) (catch Exception _ nil)))

(def ^:private fmt-day (DateTimeFormatter/ofPattern "EEE d MMM yyyy" Locale/UK))

;; Page parsing
;;;;;;;;;;;;;;;

(def ^:private named-entities
  {"amp" "&" "nbsp" " " "lt" "<" "gt" ">" "quot" "\"" "apos" "'" "hellip" "…"
   "ndash" "–" "mdash" "—" "rsquo" "’" "lsquo" "‘" "ldquo" "“" "rdquo" "”"})

(defn- decode-entities [s]
  (str/replace s #"&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);"
               (fn [[match code]]
                 (cond
                   (re-matches #"#[xX].*" code) (String. (Character/toChars (Integer/parseInt (subs code 2) 16)))
                   (str/starts-with? code "#") (String. (Character/toChars (Integer/parseInt (subs code 1))))
                   :else (get named-entities code match)))))

(defn clean-text [html]
  (-> html
      (str/replace #"(?s)<[^>]*>" " ")
      decode-entities
      (str/replace #"[\s\u00a0]+" " ")
      str/trim))

(defn month-named [s]
  (when (and s (>= (count s) 3))
    (let [s (str/lower-case s)]
      (some #(when (str/starts-with? (str/lower-case (.name ^Month %)) s) %) (Month/values)))))

(defn page-rows
  "Each table row with any content, as {:month <Month or nil> :cells [...]}.
  The month comes from the <h3> heading above the row's table."
  [html]
  (:rows
   (reduce (fn [{:keys [month] :as acc} [_ heading row]]
             (if heading
               (let [t (clean-text heading)]
                 (assoc acc :month (when (re-matches #"[A-Za-z]+" t) (month-named t))))
               (let [cells (->> (re-seq #"(?s)<td[^>]*>(.*?)</td>" row)
                                (map (comp clean-text second))
                                reverse (drop-while str/blank?) reverse vec)]
                 (cond-> acc
                   (seq cells) (update :rows conj {:month month :cells cells})))))
           {:month nil :rows []}
           (re-seq #"(?s)<h3[^>]*>(.*?)</h3>|<tr[^>]*>(.*?)</tr>" html))))

(def past-days-on-page
  "The page keeps a month or two of past entries; anything older than this is read as next year's."
  120)

(defn- upcoming-date
  "The page gives no years, so take the first matching date no more than past-days-on-page ago."
  [^Month month day ^LocalDate today]
  (let [cutoff (.minusDays today past-days-on-page)]
    (->> [(dec (.getYear today)) (.getYear today) (inc (.getYear today))]
         (keep #(try (LocalDate/of (int %) month (int day)) (catch Exception _ nil)))
         (remove #(.isBefore ^LocalDate % cutoff))
         first)))

(def ^:private date-pattern
  #"(?i)(\d{1,2})(?:st|nd|rd|th)?(?:\s*(?:-|–|to)\s*(\d{1,2})(?:st|nd|rd|th)?)?(?:\s+([a-z]+))?(?:\s+(\d{4}))?")

(defn parse-row
  "Returns {:date :to? :text :year-inferred?} for a readable row, or {:problem ...}."
  [{:keys [month cells]} today]
  (let [[date-text text] cells]
    (if (or (not= 2 (count cells)) (str/blank? date-text) (str/blank? text))
      {:problem "expected a date and a description"}
      (let [[_ day end-day month-name year] (re-matches date-pattern date-text)
            m (if month-name (month-named month-name) month)]
        (cond
          (not day) {:problem (str "can't read the date \"" date-text "\"")}
          (not m) {:problem (str "no month for \"" date-text "\"")}
          :else
          (let [start (try (if year
                             (LocalDate/of (Integer/parseInt year) ^Month m (Integer/parseInt day))
                             (upcoming-date m (Integer/parseInt day) today))
                           (catch Exception _ nil))
                end (when (and start end-day)
                      (try (.withDayOfMonth ^LocalDate start (Integer/parseInt end-day))
                           (catch Exception _ nil)))]
            (cond
              (not start) {:problem (str "\"" date-text "\" isn't a real date")}
              (and end-day (or (not end) (not (.isAfter ^LocalDate end start))))
              {:problem (str "can't read the date range \"" date-text "\"")}
              :else (cond-> {:date start :text text :year-inferred? (not year)}
                      end (assoc :to end)))))))))

;; Working out who an entry is for
;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;

(defn- normalise-name [s]
  (str/lower-case (str/replace s #"[^A-Za-z]" "")))

(defn- class-pattern
  "Matches the class name with optional spaces or hyphens between letters (\"Mc Queen\", \"Kanneh Mason\")."
  [class-name]
  (re-pattern (str "(?i)\\b"
                   (str/join "[\\s-]?" (filter #(Character/isLetter ^char %) class-name))
                   "\\b")))

(defn classes-for
  "The class names in force in a school year: the latest entry in classes.edn from that
  year or before (or the earliest, for years before the first entry)."
  [classes-by-year school-year]
  (let [years (sort (keys classes-by-year))]
    (get classes-by-year (or (last (filter #(<= % school-year) years)) (first years)))))

(defn classes-problems [classes-by-year]
  (cond
    (not (and (map? classes-by-year) (seq classes-by-year)))
    [(str classes-file " must be a map of school years (e.g. 2026) to class names by year group")]
    :else
    (for [[y m] classes-by-year
          :let [msg (cond
                      (not (int? y)) "the key must be the year the school year starts, e.g. 2026"
                      (not (map? m)) "must be a map of year groups to class names"
                      (seq (remove (set year-groups) (keys m))) (str "year groups must be from " year-groups)
                      (not (every? #(and (vector? %) (every? string? %)) (vals m))) "class names must be vectors of strings")]
          :when msg]
      (str classes-file " " (pr-str y) ": " msg))))

(defn- class-matchers [classes]
  {:classes (for [[year-group names] classes, n names]
              {:year-group year-group :name n :pattern (class-pattern n)})
   :known-classes (set (for [[_ names] classes, n names] (normalise-name n)))})

(defn context
  "Everything classify needs, built once from classes.edn and the holiday entries."
  [classes-by-year holiday-entries]
  {:classes-by-year (into {} (map (fn [[y m]] [y (class-matchers m)])) classes-by-year)
   :closures (holidays/closure-dates holiday-entries)
   :early-finishes (holidays/dates-of-kind holiday-entries :early-finish)})

(defn- year-code->index [code]
  (case (str/upper-case code) "N" -1 "R" 0 (Integer/parseInt code)))

(def ^:private whole-school #"(?i)whole school|rest of (?:the )?school|\bPSA\b")
(def ^:private year-range #"(?i)\byears?\s*([NR1-6])\s*(?:-|–|to)\s*([NR1-6])\b")
(def ^:private single-year #"(?i)\b(?:years?|yr|y)\s?([R1-6])\b")
(def ^:private named-class #"\b([A-Z][a-z]+(?:[\s-][A-Z][a-z]+)?)\s+[Cc]lass(?:es)?\b")

(defn- duplicate-check
  "Term-date entries (training days, last and first days of term) are already in the holiday
  data. Skip them when the holiday data agrees; flag them when it doesn't."
  [{:keys [closures early-finishes]} ^LocalDate date text]
  (cond
    (re-find #"(?i)training day|\binset\b" text)
    (if (closures date) :duplicate "says it's a training day, but data/holidays.edn has no closure that day")

    (re-find #"(?i)last day of .*term" text)
    (if (early-finishes date) :duplicate "says it's the last day of term, but data/holidays.edn has no early finish that day")

    (re-find #"(?i)pupils return|first day of .*term|welcome back" text)
    (if (closures (.minusDays date 1)) :duplicate "says pupils return, but data/holidays.edn has no closure the day before")))

(defn classify
  "Returns {:audience :all | #{year-group ...}, :uncertain [reasons]} or {:skip reason}."
  [{:keys [classes-by-year] :as ctx} {:keys [date text]}]
  (let [date (if (string? date) (LocalDate/parse date) date)
        {:keys [classes known-classes]} (classes-for classes-by-year (academic-year date))
        dup (duplicate-check ctx date text)]
    (if (= :duplicate dup)
      {:skip "already in the holiday dates"}
      (let [weekend (when (#{DayOfWeek/SATURDAY DayOfWeek/SUNDAY} (.getDayOfWeek date))
                      (str (.format date fmt-day) " is a weekend"))
            ranges (re-seq year-range text)
            range-years (for [[_ a b] ranges, i (range (year-code->index a) (inc (year-code->index b)))] i)
            without-ranges (reduce #(str/replace %1 (first %2) " ") text ranges)
            named-years (concat (map (comp year-code->index second) (re-seq single-year without-ranges))
                                (when (re-find #"(?i)\breception\b" text) [0])
                                (when (re-find #"(?i)\bnursery\b" text) [-1]))
            explicit (set (concat range-years named-years))
            found-classes (filter #(re-find (:pattern %) text) classes)
            class-years (set (map (comp year-index :year-group) found-classes))
            unknown (for [[_ n] (re-seq named-class text)
                          :when (not (or (known-classes (normalise-name n))
                                         (known-classes (normalise-name (last (str/split n #"[\s-]"))))))]
                      n)
            conflict (when (and (seq explicit) (seq class-years) (not (every? explicit class-years)))
                       (str "mentions " (str/join ", " (map (comp year-group-labels index->year-group) (sort explicit)))
                            " and the " (str/join ", " (map :name found-classes)) " class, which don't match"))
            years (into explicit class-years)
            ;; Reception to Year 6 is every pupil but Nursery. Treating it as whole-school keeps it
            ;; out of the per-child feeds, where siblings would otherwise see it twice.
            all? (or (re-find whole-school text) (empty? years) (every? years (range 0 7)))
            uncertain (remove nil? (concat [(when (string? dup) dup) weekend conflict]
                                           (for [n unknown]
                                             (str "mentions \"" n " Class\", which isn't in " classes-file
                                                  (format " for %d–%02d" (academic-year date) (mod (inc (academic-year date)) 100))))))]
        {:audience (if all? :all (into (sorted-set-by #(compare (year-index %1) (year-index %2)))
                                       (map index->year-group) years))
         :uncertain (vec uncertain)}))))

(def far-ahead-days
  "Inferred dates further ahead than this are flagged: the row may be a stale entry from
  more than past-days-on-page ago, read as next year's. Must be under 365 - past-days-on-page."
  180)

(defn tag
  "A newly scraped row as a stored entry, with its audience (or :skip) worked out,
  and the reasons a human should check it."
  [ctx ^LocalDate today {:keys [date to text year-inferred?]}]
  (let [{:keys [audience skip uncertain]} (classify ctx {:date date :text text})
        far (when (and year-inferred? (> (.between ChronoUnit/DAYS today date) far-ahead-days))
              (str "is more than " (quot far-ahead-days 30) " months away, so the year may be wrong"))]
    {:entry (cond-> {:date (str date) :text text}
              to (assoc :to (str to))
              true (assoc :first-seen (str today))
              skip (assoc :skip skip)
              (not skip) (assoc :audience audience))
     :uncertain (vec (remove nil? (conj (vec uncertain) far)))}))

;; Merging scrapes
;;;;;;;;;;;;;;;;;;

(defn entry-key [{:keys [date text]}] [(str date) text])

(defn merge-scrape
  "Merges one scrape (page rows) into the stored data. Existing entries are never changed,
  so hand edits survive. Entries stay once their date has scrolled off the top of the page;
  an entry still within the page's date range but no longer on it was cancelled or
  reworded, so it goes."
  [ctx {stored-entries :entries stored-unreadable :unreadable} rows ^LocalDate today]
  (let [parsed (map #(merge % (parse-row % today)) rows)
        readable (remove :problem parsed)
        _ (when (empty? readable)
            (throw (ex-info "No readable key dates on the page; has its layout changed?" {})))
        window-start (reduce #(if (.isBefore ^LocalDate %2 %1) %2 %1) (map :date readable))
        page-keys (set (map entry-key readable))
        stored-keys (set (map entry-key stored-entries))
        kept (filter #(or (page-keys (entry-key %))
                          (.isBefore (LocalDate/parse (:date %)) window-start))
                     stored-entries)
        added (->> readable
                   (remove #(stored-keys (entry-key %)))
                   (into {} (map (juxt entry-key identity)))
                   vals
                   (map #(tag ctx today %))
                   (sort-by (comp (juxt :date :text) :entry)))
        seen-unreadable (into {} (map (juxt :cells :first-seen)) stored-unreadable)
        unreadable (->> (filter :problem parsed)
                        (map (fn [{:keys [cells problem]}]
                               {:cells cells :problem problem
                                :first-seen (get seen-unreadable cells (str today))}))
                        distinct)]
    {:data {:entries (vec (sort-by (juxt :date :text) (concat kept (map :entry added))))
            :unreadable (vec unreadable)}
     :added added
     :removed (remove (set kept) stored-entries)
     :new-unreadable (remove #(seen-unreadable (:cells %)) unreadable)}))

;; Checking hand edits
;;;;;;;;;;;;;;;;;;;;;;

(def ^:private entry-keys #{:date :to :text :first-seen :audience :skip :title :event-date :event-to})

(defn entry-problems [entries]
  (for [{:keys [date text first-seen audience skip title] :as e} entries
        :let [bad-date (some #(when-let [s (get e %)] (when-not (and (string? s) (parse-date s)) [% s]))
                             [:date :to :first-seen :event-date :event-to])
              msg (cond
                    (not (and (string? date) (string? text) first-seen)) "needs :date, :text and :first-seen"
                    (seq (remove entry-keys (keys e))) (str "unknown keys " (vec (remove entry-keys (keys e))))
                    bad-date (str (first bad-date) " isn't a YYYY-MM-DD date: " (pr-str (second bad-date)))
                    (= (some? audience) (some? skip)) "needs either :audience or :skip, not both"
                    (and skip (not (string? skip))) ":skip must be a reason, e.g. \"duplicate\""
                    (and audience (not= :all audience)
                         (not (and (set? audience) (seq audience) (every? (set year-groups) audience))))
                    (str ":audience must be :all or a set of " year-groups)
                    (and title (not (string? title))) ":title must be a string")]
        :when msg]
    (str data-file " " (pr-str (entry-key e)) ": " msg)))

;; Feeds
;;;;;;;;

(defn event-dates
  "The entry's [start end], using any hand-corrected dates."
  [{:keys [date to event-date event-to]}]
  (let [start (LocalDate/parse (or event-date date))]
    [start (if-let [end (or event-to (when-not event-date to))] (LocalDate/parse end) start)]))

(defn for-cohort?
  "Cohorts are named by the year they started Reception, so their year group changes each September."
  [{:keys [audience] :as entry} cohort]
  (and (not= :all audience)
       (contains? (set (map year-index audience))
                  (- (academic-year (first (event-dates entry))) cohort))))

(defn ->event [{:keys [date text title] :as entry}]
  (let [[from to] (event-dates entry)]
    {:uid (str "kd-" (.format (LocalDate/parse date) DateTimeFormatter/BASIC_ISO_DATE) "-"
               (Integer/toHexString (.hashCode ^String text)))
     :from from
     :to to
     :summary (or title text)
     :description (str "From the school's key dates: " page-url)}))

;; Report
;;;;;;;;;

(defn- audience-text [{:keys [audience skip]}]
  (cond skip (str "nobody (skipped: " skip ")")
        (= :all audience) "everyone"
        :else (str/join ", " (map year-group-labels audience))))

(defn report
  "Markdown for a GitHub issue, or nil when there's nothing to check."
  [{:keys [uncertain unreadable removed]}]
  (when (or (seq uncertain) (seq unreadable) (seq removed))
    (str/join
     "\n"
     (concat
      ["The key dates refresh found entries that need a human to check them."
       ""
       (str "To correct an entry, edit it in `" data-file "` (its fields are explained at the top of the file), "
            "or improve the rules in `src/stmarks/key_dates.clj` for entries still to come. Then close this issue.")]
      (when (seq uncertain)
        (concat ["" "## Published, but the rules weren't sure" ""]
                (for [{{:keys [date text] :as e} :entry reasons :uncertain} uncertain]
                  (str "- **" date "** " text "\n"
                       "  - Published for: " (audience-text e) "\n"
                       "  - Why: " (str/join "; " reasons)))))
      (when (seq unreadable)
        (concat ["" "## Not published: couldn't read the row" ""]
                (for [{:keys [cells problem]} unreadable]
                  (str "- " (str/join " | " cells) " (" problem ")"))))
      (when (seq removed)
        (concat ["" "## Removed: no longer on the page" ""
                 (str "Usually cancelled or reworded (a reworded entry appears again as a new one, "
                      "without any hand edits). If the school removed these by mistake, they'll come back "
                      "when the page is fixed.")
                 ""]
                (for [{:keys [date text] :as e} removed]
                  (str "- **" date "** " text " (was for " (audience-text e) ")"))))))))
