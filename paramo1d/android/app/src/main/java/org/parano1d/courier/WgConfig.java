package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

/**
 * Bring-your-own VPN (owner, 6 Dec): the person imports a WireGuard (or AmneziaWG) configuration from their own VPN
 * provider. Only the wallet's own traffic uses it. This reads the standard .conf text on the phone and refuses anything
 * malformed. The result holds a private key: it is kept only in its own encrypted store (vpn.pmc), never in logs,
 * backups, exports, crash reports or the app's screen data.
 */
final class WgConfig {
    private WgConfig() {}

    static final class Invalid extends Exception { Invalid(String message) { super(message); } }

    /** Parse .conf text into what the tunnel takes. The endpoint keeps its host name; the app resolves it at start. */
    static JSONObject parse(String text) throws Exception {
        if (text == null || text.length() > 16 * 1024) throw new Invalid("This isn't a VPN configuration file.");
        String section = ""; int interfaces = 0, peers = 0;
        String privateKey = null, peerKey = null, preshared = null, endpoint = null;
        JSONArray addresses = new JSONArray(), dns = new JSONArray(); JSONObject parameters = new JSONObject();
        int keepalive = 0, mtu = 0;
        for (String raw : text.replace("\r", "").split("\n")) {
            String line = raw.trim();
            int hash = line.indexOf('#'); if (hash >= 0) line = line.substring(0, hash).trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.ROOT);
                if (section.equals("interface")) interfaces++; else if (section.equals("peer")) peers++; else throw new Invalid("Unknown section [" + section + "].");
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) throw new Invalid("This isn't a VPN configuration file.");
            String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT), value = line.substring(eq + 1).trim();
            if (section.equals("interface")) {
                switch (key) {
                    case "privatekey": privateKey = key32(value, "private key"); break;
                    case "address": for (String a : list(value)) addresses.put(address(a)); break;
                    case "dns": for (String d : list(value)) { if (!ip(d)) throw new Invalid("Its DNS line has a name, not an address. Use the provider's DNS address."); dns.put(d); } break;
                    case "mtu": mtu = number(value, 1100, 1500, "MTU"); break;
                    case "listenport": case "fwmark": case "table": case "saveconfig": break; // not used inside an app
                    case "preup": case "postup": case "predown": case "postdown": throw new Invalid("This configuration runs scripts, which the wallet never does. Remove the PreUp/PostUp lines.");
                    case "jc": case "jmin": case "jmax": case "s1": case "s2": case "s3": case "s4": case "h1": case "h2": case "h3": case "h4":
                        if (!value.matches("[0-9A-Za-z-]{1,32}")) throw new Invalid("Its " + key + " value is malformed.");
                        parameters.put(key, value); break;
                    default: throw new Invalid("Its [Interface] has a line the wallet doesn't support: " + key + ".");
                }
            } else if (section.equals("peer")) {
                switch (key) {
                    case "publickey": peerKey = key32(value, "server public key"); break;
                    case "presharedkey": preshared = key32(value, "preshared key"); break;
                    case "endpoint": endpoint = endpoint(value); break;
                    case "persistentkeepalive": keepalive = value.equalsIgnoreCase("off") ? 0 : number(value, 0, 600, "PersistentKeepalive"); break;
                    case "allowedips": break; // the app sends only its own traffic, all of it through the tunnel
                    default: throw new Invalid("Its [Peer] has a line the wallet doesn't support: " + key + ".");
                }
            } else throw new Invalid("This isn't a VPN configuration file.");
        }
        if (interfaces != 1) throw new Invalid("It needs exactly one [Interface] section.");
        if (peers != 1) throw new Invalid(peers == 0 ? "It has no [Peer] (server) section." : "It has more than one server; import a configuration with one [Peer].");
        if (privateKey == null) throw new Invalid("It has no PrivateKey.");
        if (peerKey == null) throw new Invalid("It has no server PublicKey.");
        if (endpoint == null) throw new Invalid("It has no Endpoint.");
        if (addresses.length() == 0 || addresses.length() > 8) throw new Invalid("It has no Address.");
        if (dns.length() == 0) throw new Invalid("It has no DNS server. Add the DNS line your provider gives you.");
        if (dns.length() > 4) throw new Invalid("It lists too many DNS servers.");
        JSONObject result = new JSONObject().put("private_key", privateKey).put("peer_public_key", peerKey).put("endpoint_host", endpoint)
            .put("addresses", addresses).put("dns", dns).put("keepalive", keepalive).put("mtu", mtu).put("parameters", parameters);
        if (preshared != null) result.put("preshared_key", preshared);
        return result;
    }

    /** What the app may show about a saved configuration: never a key. */
    static JSONObject summary(JSONObject config) throws Exception {
        String host = config.optString("endpoint_host"); int colon = host.lastIndexOf(':');
        return new JSONObject().put("server", colon > 0 ? host.substring(0, colon).replace("[", "").replace("]", "") : host)
            .put("addresses", config.optJSONArray("addresses")).put("amnezia", config.optJSONObject("parameters") != null && config.getJSONObject("parameters").length() > 0);
    }

    static String key32(String value, String what) throws Invalid {
        byte[] bytes;
        try { bytes = java.util.Base64.getDecoder().decode(value); } catch (IllegalArgumentException bad) { throw new Invalid("Its " + what + " is malformed."); }
        if (bytes.length != 32) throw new Invalid("Its " + what + " is malformed.");
        StringBuilder hex = new StringBuilder(); for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        java.util.Arrays.fill(bytes, (byte) 0);
        return hex.toString();
    }
    private static String[] list(String value) { return value.split("\\s*,\\s*"); }
    private static int number(String value, int min, int max, String what) throws Invalid {
        try { int n = Integer.parseInt(value); if (n < min || n > max) throw new NumberFormatException(); return n; }
        catch (NumberFormatException bad) { throw new Invalid("Its " + what + " value is out of range."); }
    }
    static boolean ip(String value) {
        if (value.matches("\\d{1,3}(\\.\\d{1,3}){3}")) { for (String part : value.split("\\.")) if (Integer.parseInt(part) > 255) return false; return true; }
        return value.contains(":") && value.matches("[0-9A-Fa-f:.]+") && value.length() <= 45;
    }
    private static String address(String value) throws Invalid {
        String ipPart = value; int slash = value.indexOf('/');
        if (slash >= 0) { ipPart = value.substring(0, slash); int bits; try { bits = Integer.parseInt(value.substring(slash + 1)); } catch (NumberFormatException bad) { throw new Invalid("Its Address is malformed."); }
            if (bits < 0 || bits > (ipPart.contains(":") ? 128 : 32)) throw new Invalid("Its Address is malformed."); }
        if (!ip(ipPart)) throw new Invalid("Its Address is malformed.");
        return value;
    }
    private static String endpoint(String value) throws Invalid {
        String host, port;
        if (value.startsWith("[")) { int close = value.indexOf("]:"); if (close < 0) throw new Invalid("Its Endpoint is malformed."); host = value.substring(1, close); port = value.substring(close + 2); }
        else { int colon = value.lastIndexOf(':'); if (colon <= 0 || value.indexOf(':') != colon) throw new Invalid("Its Endpoint is malformed."); host = value.substring(0, colon); port = value.substring(colon + 1); }
        int p = number(port, 1, 65535, "Endpoint port");
        if (!ip(host) && !host.matches("(?i)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+")) throw new Invalid("Its Endpoint is malformed.");
        return (host.contains(":") ? "[" + host + "]" : host) + ":" + p;
    }
}
