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

(deftest infers-the-nearest-year
  (are [today-str date-text expected]
       (= expected (str (:date (kd/parse-row {:month nil :cells [date-text "x"]} (LocalDate/parse today-str)))))
    "2026-12-24" "3rd November" "2026-11-03"
    "2026-12-24" "29th January" "2027-01-29"
    "2027-02-10" "1st December" "2026-12-01"
    "2026-12-24" "4th June 2026" "2026-06-04"))

(deftest reads-date-ranges
  (let [{:keys [date to]} (kd/parse-row {:month nil :cells ["8th – 10th December" "Book week"]} today)]
    (is (= ["2026-12-08" "2026-12-10"] [(str date) (str to)]))))

(deftest merges-scrapes
  (let [stored {:entries [{:date "2026-09-10" :text "Old trip" :first-seen "2026-09-01"}
                          {:date "2026-11-12" :text "Rigby Class Assembly" :first-seen "2026-10-01"}
                          {:date "2026-12-10" :text "Cancelled thing" :first-seen "2026-10-01"}]
                :unreadable []}
        {:keys [data added removed new-unreadable]} (kd/merge-scrape stored (kd/page-rows page) today)
        texts (set (map :text (:entries data)))]
    (testing "entries before the page's first date are kept"
      (is (texts "Old trip")))
    (testing "entries within the page's dates but no longer on it are removed"
      (is (not (texts "Cancelled thing")))
      (is (= ["Cancelled thing"] (map :text removed))))
    (testing "existing entries keep their first-seen date"
      (is (= "2026-10-01" (:first-seen (first (filter #(= "Rigby Class Assembly" (:text %)) (:entries data)))))))
    (testing "new entries are added"
      (is (= 4 (count added)))
      (is (every? #(= "2026-12-24" (:first-seen %)) added)))
    (testing "unreadable rows are recorded once"
      (is (= 1 (count new-unreadable)))
      (is (empty? (:new-unreadable (kd/merge-scrape data (kd/page-rows page) today))))))
  (testing "a page with no readable dates is an error, not an empty calendar"
    (is (thrown? Exception (kd/merge-scrape {:entries [] :unreadable []} (kd/page-rows "<h3>Oops</h3>") today)))))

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

(deftest applies-overrides
  (let [entry {:date "2026-11-27" :text "PSA Year 5 Cake Sale after school"}
        k (kd/entry-key entry)]
    (is (= #{:year-5} (:audience (kd/resolve-entry ctx {k {:audience #{:year-5}}} entry))))
    (is (:skip (kd/resolve-entry ctx {k {:skip true}} entry)))
    (is (= "Cake sale" (:text (kd/resolve-entry ctx {k {:text "Cake sale"}} entry))))
    (is (empty? (:uncertain (kd/resolve-entry ctx {(kd/entry-key {:date "2026-11-12" :text "Hepworth Class Assembly"}) {:audience :all}}
                                              {:date "2026-11-12" :text "Hepworth Class Assembly"}))))
    (is (= [["2026-01-01" "gone"]] (kd/orphaned-overrides {["2026-01-01" "gone"] {:skip true} k {:skip true}} [entry])))
    (is (empty? (kd/override-problems {k {:audience #{:year-5}}})))
    (is (seq (kd/override-problems {k {:audience #{:year-7}}})))
    (is (seq (kd/override-problems {k {:colour "red"}})))))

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
