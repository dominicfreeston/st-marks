(ns stmarks.key-dates-test
  (:require [clojure.string :as str]
            [clojure.test :refer [are deftest is testing]]
            [stmarks.holidays :as holidays]
            [stmarks.key-dates :as kd])
  (:import (java.time LocalDate)))

(def today (LocalDate/parse "2026-12-24"))

(def page
  "<h3>November</h3><table><tbody>
   <tr><td>2nd November</td><td>Staff Training Day school closed to pupils</td></tr>
   <tr><td>12th November</td><td>Rigby Class Assembly</td></tr>
   <tr><td> </td><td> </td></tr>
   </tbody></table>
   <h3>December</h3><table><tbody>
   <tr><td>8th</td><td>Nursery Christmas performance to parents</td><td> </td></tr>
   <tr><td>14th December</td><td>Rock Steady &#8211; concert&nbsp;10am</td></tr>
   </tbody></table>
   <h3>January</h3><table><tbody>
   <tr><td>11th January </td><td>Year 2 Trip to The Mandir</td></tr>
   <tr><td>sometime</td><td>Mystery trip</td></tr>
   </tbody></table>
   <h3>Curriculum Books</h3>")

(def ctx (kd/context (kd/read-classes) (holidays/read-entries)))

(defn- audience [text & [date]]
  (:audience (kd/classify ctx {:date (or date "2026-11-12") :text text})))

(deftest parses-the-page
  (let [rows (kd/page-rows page)
        parsed (map #(kd/parse-row % today) rows)]
    (is (= 6 (count rows)) "blank rows are dropped")
    (is (= [["2026-11-02" "Staff Training Day school closed to pupils"]
            ["2026-11-12" "Rigby Class Assembly"]
            ["2026-12-08" "Nursery Christmas performance to parents"]
            ["2026-12-14" "Rock Steady – concert 10am"]
            ["2027-01-11" "Year 2 Trip to The Mandir"]]
           (map (juxt (comp str :date) :text) (remove :problem parsed))))
    (is (= "can't read the date \"sometime\"" (:problem (last parsed))))))

(deftest infers-the-year
  (are [today-str date-text expected]
       (= expected (str (:date (kd/parse-row {:month nil :cells [date-text "x"]} (LocalDate/parse today-str)))))
    "2026-12-24" "3rd November" "2026-11-03"
    "2026-12-24" "29th January" "2027-01-29"
    "2027-02-10" "1st December" "2026-12-01"
    "2026-12-24" "9th July" "2027-07-09"
    "2027-03-01" "15th October" "2027-10-15"
    "2027-07-15" "8th September" "2027-09-08"
    "2026-12-24" "4th June 2026" "2026-06-04")
  (is (false? (:year-inferred? (kd/parse-row {:month nil :cells ["4th June 2026" "x"]} today)))))

(deftest flags-dates-far-ahead
  (is (< kd/far-ahead-days (- 365 kd/past-days-on-page)) "otherwise nothing could ever be flagged")
  (let [far (kd/tag ctx today (kd/parse-row {:month nil :cells ["20th July" "Year 4 trip"]} today))
        near (kd/tag ctx today (kd/parse-row {:month nil :cells ["20th May" "Year 4 trip"]} today))]
    (is (= "2027-07-20" (get-in far [:entry :date])))
    (is (some #(str/includes? % "months away") (:uncertain far)))
    (is (empty? (:uncertain near)))))

(deftest reads-date-ranges
  (let [{:keys [date to]} (kd/parse-row {:month nil :cells ["8th – 10th December" "Book week"]} today)]
    (is (= ["2026-12-08" "2026-12-10"] [(str date) (str to)]))))

(deftest merges-scrapes
  (let [edited {:date "2026-11-12" :text "Rigby Class Assembly" :first-seen "2026-10-01"
                :audience :all :title "Rigby assembly (all welcome)"}
        stored {:entries [{:date "2026-09-10" :text "Old trip" :first-seen "2026-09-01" :audience :all}
                          edited
                          {:date "2026-12-10" :text "Cancelled thing" :first-seen "2026-10-01" :audience :all}]
                :unreadable []}
        {:keys [data added removed new-unreadable]} (kd/merge-scrape ctx stored (kd/page-rows page) today)
        by-text (into {} (map (juxt :text identity)) (:entries data))]
    (testing "entries before the page's first date are kept"
      (is (by-text "Old trip")))
    (testing "entries within the page's dates but no longer on it are removed"
      (is (not (by-text "Cancelled thing")))
      (is (= ["Cancelled thing"] (map :text removed))))
    (testing "existing entries, including hand edits, are left alone"
      (is (= edited (by-text "Rigby Class Assembly"))))
    (testing "new entries are added and tagged"
      (is (= 4 (count added)))
      (is (every? #(= "2026-12-24" (get-in % [:entry :first-seen])) added))
      (is (= #{:nursery} (:audience (by-text "Nursery Christmas performance to parents"))))
      (is (= "already in the holiday dates" (:skip (by-text "Staff Training Day school closed to pupils")))))
    (testing "the stored data passes the checks"
      (is (empty? (kd/entry-problems (:entries data)))))
    (testing "unreadable rows are recorded once"
      (is (= 1 (count new-unreadable)))
      (is (empty? (:new-unreadable (kd/merge-scrape ctx data (kd/page-rows page) today))))))
  (testing "a page with no readable dates is an error, not an empty calendar"
    (is (thrown? Exception (kd/merge-scrape ctx {:entries [] :unreadable []} (kd/page-rows "<h3>Oops</h3>") today)))))

(deftest reports-what-needs-checking
  (let [r (kd/report {:uncertain [{:entry {:date "2027-02-03" :text "Hepworth Class Assembly" :audience :all}
                                   :uncertain ["mentions \"Hepworth Class\""]}]
                      :unreadable [{:cells ["TBC" "Sports day"] :problem "can't read the date \"TBC\""}]
                      :removed [{:date "2027-01-22" :text "Sawhney Class Assembly" :audience #{:year-3}}]})]
    (is (str/includes? r "Published for: everyone"))
    (is (str/includes? r "TBC | Sports day"))
    (is (str/includes? r "**2027-01-22** Sawhney Class Assembly (was for Year 3)")))
  (is (nil? (kd/report {:uncertain [] :unreadable [] :removed []}))))

(deftest works-out-the-audience
  (are [text expected] (= expected (audience text))
    "Year 5 Palmer Class science museum trip" #{:year-5}
    "Y6 Harris Trip – Docklands Museum" #{:year-6}
    "Rigby Class Assembly" #{:year-5}
    "Zephaniah Assembly" #{:year-4}
    "Mc Queen Christmas performance to parents" #{:reception}
    "Kanneh Mason Class Assembly" #{:year-3}
    "Nursery Christmas performance to parents" #{:nursery}
    "Reception phonics workshop" #{:reception}
    "Flu Spray – NHS Nurses in school Years R – 6" :all
    "Years 3 – 4 swimming" #{:year-3 :year-4}
    "Year 6 Parents meeting PGL 2027" #{:year-6}
    "PSA Year 5 Cake Sale after school" :all
    "Nursery open usual times finishing at 3.20pm – rest of school early closure 1.30pm" :all
    "Whole School Parents’ evening – Early closure 1.30pm" :all
    "Book Fair after school this week" :all))

(deftest flags-uncertain-entries
  (testing "unknown class name"
    (let [r (kd/classify ctx {:date "2026-11-12" :text "Hepworth Class Assembly"})]
      (is (= :all (:audience r)))
      (is (str/includes? (first (:uncertain r)) "Hepworth Class"))))
  (testing "class and year that don't match"
    (let [r (kd/classify ctx {:date "2026-11-12" :text "Year 3 Rigby Class trip"})]
      (is (= #{:year-3 :year-5} (:audience r)))
      (is (seq (:uncertain r)))))
  (testing "weekend date"
    (is (seq (:uncertain (kd/classify ctx {:date "2026-11-14" :text "Year 4 trip"})))))
  (testing "training day the holiday data doesn't know about"
    (let [r (kd/classify ctx {:date "2026-11-12" :text "Staff Training Day school closed to pupils"})]
      (is (not (:skip r)))
      (is (seq (:uncertain r)))))
  (testing "certain entries aren't flagged"
    (is (empty? (:uncertain (kd/classify ctx {:date "2026-11-12" :text "Rigby Class Assembly"}))))))

(deftest skips-term-dates-already-in-the-holiday-feed
  (are [date text] (:skip (kd/classify ctx {:date date :text text}))
    "2026-11-02" "Staff Training Day school closed to pupils"
    "2026-11-03" "Pupils return to school – Welcome back"
    "2026-12-18" "Last day of Autumn Term early closure 1.30pm"
    "2027-01-05" "Welcome back – First day of Spring Term"))

(deftest uses-hand-edits
  (let [entry {:date "2026-11-27" :text "PSA Year 5 Cake Sale after school" :first-seen "2026-11-01" :audience :all}
        event (kd/->event (assoc entry :title "Cake sale" :event-date "2026-11-28"))]
    (is (= "Cake sale" (:summary event)))
    (is (= ["2026-11-28" "2026-11-28"] (map str [(:from event) (:to event)])))
    (is (= (:uid (kd/->event entry)) (:uid event)) "corrections don't change the event's identity")
    (is (= ["2026-12-08" "2026-12-10"] (map str (kd/event-dates {:date "2026-12-08" :to "2026-12-10"})))))
  (let [ok {:date "2026-11-27" :text "x" :first-seen "2026-11-01"}]
    (are [entry] (empty? (kd/entry-problems [entry]))
      (assoc ok :audience :all)
      (assoc ok :audience #{:year-5})
      (assoc ok :skip "duplicate" :title "y" :event-date "2026-11-28"))
    (are [entry] (seq (kd/entry-problems [entry]))
      ok
      (assoc ok :audience #{:year-7})
      (assoc ok :audience :all :skip "duplicate")
      (assoc ok :skip true)
      (assoc ok :audience :all :event-date "28/11/2026")
      (assoc ok :audience :all :colour "red"))))

(deftest class-names-apply-per-school-year
  (let [classes {2026 {:year-5 ["Palmer" "Rigby"]}
                 2027 {:year-4 ["Palmer"] :year-5 ["Attenborough"]}}
        ctx (kd/context classes [])
        classify #(kd/classify ctx {:date %1 :text %2})]
    (is (= #{:year-5} (:audience (classify "2026-11-12" "Palmer Class Assembly"))))
    (is (= #{:year-4} (:audience (classify "2027-11-12" "Palmer Class Assembly")))
        "a later entry replaces the names from its school year on")
    (is (= #{:year-5} (:audience (classify "2025-11-12" "Rigby Class Assembly")))
        "years before the first entry use the first entry")
    (is (seq (:uncertain (classify "2027-11-12" "Rigby Class Assembly"))) "names dropped later are unknown"))
  (is (empty? (kd/classes-problems (kd/read-classes))))
  (is (seq (kd/classes-problems {:year-5 ["Palmer"]})))
  (is (seq (kd/classes-problems {2026 {:year-7 ["Palmer"]}})))
  (is (seq (kd/classes-problems {}))))

(deftest cohorts-move-up-each-september
  (let [palmer-trip {:audience #{:year-5} :date "2026-11-03"}
        next-year {:audience #{:year-5} :date "2027-11-03"}]
    (is (kd/for-cohort? palmer-trip 2021) "Year 5 in 2026-27 started Reception in 2021")
    (is (not (kd/for-cohort? palmer-trip 2022)))
    (is (kd/for-cohort? next-year 2022))
    (is (kd/for-cohort? {:audience #{:nursery} :date "2026-12-08"} 2027))
    (is (not (kd/for-cohort? {:audience :all :date "2026-12-08"} 2021))
        "whole-school events are in their own feed")))
