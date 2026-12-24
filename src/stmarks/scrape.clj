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

(defn- write-data! [data]
  (spit kd/data-file
        (with-out-str
          (println ";; Written by `bb scrape` from" kd/page-url)
          (println ";; Don't edit by hand; use data/key-date-overrides.edn to correct entries.")
          (binding [pprint/*print-right-margin* 120]
            (pprint/pprint data)))))

(defn -main
  "Scrapes the key dates page into data/key-dates.edn.
  With `--report FILE`, writes a GitHub issue body there when something needs checking."
  [& args]
  (let [{report-file "--report"} (apply hash-map args)
        today (LocalDate/now (ZoneId/of "Europe/London"))
        stored (kd/read-data)
        overrides (kd/read-overrides)
        ctx (kd/context (kd/read-classes) (holidays/read-entries))
        {:keys [data added removed new-unreadable]} (kd/merge-scrape stored (kd/page-rows (fetch-page)) today)
        uncertain (->> added
                       (map #(kd/resolve-entry ctx overrides %))
                       (remove :skip)
                       (filter (comp seq :uncertain)))
        report (kd/report {:uncertain uncertain
                           :unreadable new-unreadable
                           :orphans (kd/orphaned-overrides overrides (:entries data))})]
    (write-data! data)
    (println (count added) "added," (count removed) "removed," (count uncertain) "uncertain,"
             (count new-unreadable) "new unreadable rows")
    (when report-file
      (spit report-file (or report "")))))
