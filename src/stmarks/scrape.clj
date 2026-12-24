(ns stmarks.scrape
  (:require [babashka.http-client :as http]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]
            [stmarks.holidays :as holidays]
            [stmarks.key-dates :as kd])
  (:import (java.security KeyStore)
           (java.security.cert CertificateFactory)
           (java.time LocalDate ZoneId)
           (javax.net.ssl SSLContext TrustManagerFactory X509TrustManager)))

;; The school's server sends a stale intermediate instead of the one that issued its
;; certificate. Browsers download the right one from the certificate's AIA URL; Java
;; doesn't. So trust that intermediate alongside the default roots, which keeps working
;; if the school fixes its chain or renews under a CA with a correctly sent chain.
(def intermediate-cert "certs/rapidssl-g5-intermediate.pem")

(defn- trust-managers [^KeyStore store]
  (.getTrustManagers (doto (TrustManagerFactory/getInstance (TrustManagerFactory/getDefaultAlgorithm))
                       (.init store))))

(defn- school-client []
  (let [^X509TrustManager defaults (first (filter #(instance? X509TrustManager %) (trust-managers nil)))
        store (doto (KeyStore/getInstance (KeyStore/getDefaultType)) (.load nil nil))]
    (doseq [[i root] (map-indexed vector (.getAcceptedIssuers defaults))]
      (.setCertificateEntry store (str "default-" i) root))
    (with-open [in (io/input-stream intermediate-cert)]
      (.setCertificateEntry store "school-intermediate"
                            (.generateCertificate (CertificateFactory/getInstance "X.509") in)))
    (http/client {:ssl-context (doto (SSLContext/getInstance "TLS")
                                 (.init nil (trust-managers store) nil))})))

(defn fetch-page []
  (:body (http/get kd/page-url {:client (school-client)})))

(def ^:private data-header
  (str ";; Written by `bb scrape` from " kd/page-url "\n"
       ";; The scraper adds new entries and removes ones the school takes off the page, but never\n"
       ";; changes an existing entry, so you can correct these fields by hand:\n"
       ";;   :audience    :all, or a set of year groups, e.g. #{:year-5}\n"
       ";;                (:nursery :reception :year-1 :year-2 :year-3 :year-4 :year-5 :year-6)\n"
       ";;   :skip        a reason, instead of :audience, to leave the entry out of every calendar\n"
       ";;   :title       the event's title, if the page's text needs tidying\n"
       ";;   :event-date, :event-to   corrected dates, \"YYYY-MM-DD\"\n"
       ";; Don't edit :date or :text: they identify the entry on the page.\n"))

(defn write-data! [data]
  (spit kd/data-file
        (str data-header
             (binding [pprint/*print-right-margin* 120]
               (with-out-str (pprint/pprint data))))))

(defn -main
  "Scrapes the key dates page into data/key-dates.edn.
  With `--report FILE`, writes a GitHub issue body there when something needs checking."
  [& args]
  (let [{report-file "--report"} (apply hash-map args)
        today (LocalDate/now (ZoneId/of "Europe/London"))
        ctx (kd/context (kd/read-classes) (holidays/read-entries))
        {:keys [data added removed new-unreadable]}
        (kd/merge-scrape ctx (kd/read-data) (kd/page-rows (fetch-page)) today)
        uncertain (filter (comp seq :uncertain) added)
        report (kd/report {:uncertain uncertain :unreadable new-unreadable :removed removed})]
    (write-data! data)
    (println (count added) "added," (count removed) "removed," (count uncertain) "uncertain,"
             (count new-unreadable) "new unreadable rows")
    (when report-file
      (spit report-file (or report "")))))
