package com.fsp.core.backoffice;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code fsp.*} settings of the Back Office service (#21 Phase 3). Only what money needs: the gateway
 * hop credential, TigerBeetle, the PDP it asks (core), and the journal recovery test hook.
 */
@ConfigurationProperties(prefix = "fsp")
public class BackOfficeProperties {

    private final Security security = new Security();
    private final TigerBeetle tigerbeetle = new TigerBeetle();
    private final Journal journal = new Journal();
    private final Pdp pdp = new Pdp();

    public Security getSecurity() { return security; }
    public TigerBeetle getTigerBeetle() { return tigerbeetle; }
    public Journal getJournal() { return journal; }
    public Pdp getPdp() { return pdp; }

    public static class Security {
        /** What the gateway presents on /v1 and /internal (blank = closed, fail-closed). */
        private String internalCredential = "";

        public String getInternalCredential() { return internalCredential; }
        public void setInternalCredential(String v) { this.internalCredential = v; }
    }

    public static class TigerBeetle {
        private int clusterId = 0;
        private String addresses = "127.0.0.1:3000";

        public int getClusterId() { return clusterId; }
        public void setClusterId(int v) { this.clusterId = v; }
        public String getAddresses() { return addresses; }
        public void setAddresses(String v) { this.addresses = v; }
    }

    /** Test hooks for the uncertain-commit recovery harness (never true in prod). */
    public static class Journal {
        private boolean forceUnknown = false;

        public boolean isForceUnknown() { return forceUnknown; }
        public void setForceUnknown(boolean v) { this.forceUnknown = v; }
    }

    /** Core's PDP. Reached with the plane peer credential; defaults to the plane peer URL. */
    public static class Pdp {
        private String url = "";
        private int timeoutMs = 3000;

        public String getUrl() { return url; }
        public void setUrl(String v) { this.url = v; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int v) { this.timeoutMs = v; }
    }
}
