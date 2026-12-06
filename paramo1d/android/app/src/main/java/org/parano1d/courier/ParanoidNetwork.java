package org.parano1d.courier;

import java.net.URI;
import java.util.Locale;

/**
 * iOS 61 (`App/ParanoidNetwork.swift`): while Parano1d mode is on, nothing about this wallet is looked up on a server.
 * Blocked: explorer address history and transaction lookups (NOID Scan, the Parano1d World explorer API apart from the
 * public price and status), and token/NFT names, artwork and price history from tradedata. Saved artwork and history
 * still show, and receipts are settled by this phone's own chain check. Every other request keeps its own rules.
 */
final class ParanoidNetwork {
    private ParanoidNetwork() {}
    /** Mirrors the saved setting; updated whenever the view is built or the mode changes. */
    static volatile boolean on;
    static final String BLOCKED = "Off in Parano1d mode: wallet lookups stay on this phone. Saved data still shows.";

    static boolean allows(String url, boolean paranoid) {
        if (!paranoid) return true;
        URI uri;
        try { uri = URI.create(url); } catch (Exception bad) { return false; }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath();
        if (host.equals("parano1d-scan.com") || host.endsWith(".parano1d-scan.com")) return false;
        if (host.equals("tradedata.parano1d.org")) return false;
        if (host.equals("parano1dworld.com") || host.equals("www.parano1dworld.com")) {
            if (!path.startsWith("/api/explorer/")) return true;
            return path.equals("/api/explorer/price") || path.equals("/api/explorer/status");
        }
        return true;
    }
    static void require(String url) throws Exception { if (!allows(url, on)) throw new Exception(BLOCKED); }
}
