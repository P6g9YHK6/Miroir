package com.miroir;

import android.util.Base64;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * The ONVIF device and media services (Profile S, the parts NVRs use to add a camera): what the
 * phone is, its one profile, and where its stream and snapshot are. Answers SOAP 1.2 on the
 * HTTP port, at /onvif/device_service and /onvif/media_service.
 */
final class Onvif {

    /** What ONVIF says about the stream. */
    interface Device {
        /** "http" or "https". */
        String scheme();
        int httpPort();
        /** -1 while RTSP is off. */
        int rtspPort();
        /** True while the stream is in H.264 (always with RTSP on). */
        boolean h264();
        int width();
        int height();
        int fps();
        int quality();
        int bitrateKbps();
        /** The H.264 profile_idc, or 0 if not known yet. */
        int h264Profile();
        /** Who may watch, or null if anyone may. */
        RtspServer.Login login();
        AuthLimiter limiter();
        String deviceId();
        String model();
        String version();
    }

    static final class Response {
        final int status;
        final String body;
        Response(int status, String body) { this.status = status; this.body = body; }
    }

    static final String CONTENT_TYPE = "application/soap+xml; charset=utf-8";
    private static final String NS_MEDIA = "http://www.onvif.org/ver10/media/wsdl";
    /** Clocks may differ: a login made this long ago, or ahead, still counts. */
    private static final long FRESH_MS = 5 * 60_000;

    /** Answered to anyone: clients need them to learn the clock and the services before logging in. */
    private static final Set<String> OPEN = new HashSet<>(Arrays.asList(
        "GetSystemDateAndTime", "GetCapabilities", "GetServices", "GetServiceCapabilities", "GetEndpointReference"));

    private Onvif() {}

    /** The request as far as we need it: the action, its namespace, the profile asked about, and the login. */
    static final class Request {
        String action = "", namespace = "";
        String user, password, passwordType, nonce, created;
    }

    static Request parse(String body) {
        Request r = new Request();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
            p.setInput(new StringReader(body));
            boolean inBody = false;
            String text = null;
            for (int e = p.getEventType(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e == XmlPullParser.START_TAG) {
                    String name = p.getName();
                    if (inBody) {
                        r.action = name;
                        r.namespace = p.getNamespace();
                        return r;
                    }
                    if (name.equals("Body")) inBody = true;
                    else if (name.equals("Password")) r.passwordType = p.getAttributeValue(null, "Type");
                    text = null;
                } else if (e == XmlPullParser.TEXT) {
                    text = p.getText();
                } else if (e == XmlPullParser.END_TAG && text != null) {
                    String t = text.trim();
                    switch (p.getName()) {
                        case "Username": r.user = t; break;
                        case "Password": r.password = t; break;
                        case "Nonce":    r.nonce = t; break;
                        case "Created":  r.created = t; break;
                        default: break;
                    }
                    text = null;
                }
            }
        } catch (XmlPullParserException | IOException e) {
            r.action = "";
        }
        return r;
    }

    /**
     * Answers one SOAP request. {@code host} is what the client called the phone (its Host
     * header, without the port), so the addresses given back are ones it can reach.
     */
    static Response handle(String body, Map<String, String> headers, String host, String clientKey, Device d) {
        Request r = parse(body);
        if (r.action.isEmpty()) return fault(false, "ter:WellFormed", "Not a SOAP request");
        if (!OPEN.contains(r.action) && !authorized(r, headers, clientKey, d)) {
            return fault(false, "ter:NotAuthorized", "Sender not authorized");
        }
        boolean media = NS_MEDIA.equals(r.namespace);
        String base = d.scheme() + "://" + hostPart(host) + ":" + d.httpPort();
        String out = media ? mediaAction(r.action, base, host, d) : deviceAction(r.action, base, host, d);
        if (out == null) return fault(true, "ter:ActionNotSupported", "Not supported: " + r.action);
        return new Response(200, envelope(out));
    }

    // ---- Login ---------------------------------------------------------------------------------

    private static boolean authorized(Request r, Map<String, String> headers, String clientKey, Device d) {
        RtspServer.Login login = d.login();
        if (login == null) return true;
        AuthLimiter limiter = d.limiter();
        if (limiter.blockedMs(clientKey) > 0) return false;
        String http = headers.get("authorization");
        String tried = r.password != null ? r.user + ":" + r.password : http;
        boolean ok = (r.password != null && tokenOk(r, login, System.currentTimeMillis()))
            || (http != null && http.regionMatches(true, 0, "Basic ", 0, 6) && RtspServer.credentialsOk(http, "POST", login, ""));
        if (ok) limiter.right(clientKey);
        else if (tried != null) limiter.wrong(clientKey, tried);
        return ok;
    }

    /** A WS-Security UsernameToken: the password as is, or digested with the nonce and the time. */
    static boolean tokenOk(Request r, RtspServer.Login login, long nowMs) {
        if (r.user == null || r.password == null) return false;
        boolean userOk = login.user == null || MiroirService.constantTimeEquals(r.user, login.user);
        boolean digest = r.passwordType != null && r.passwordType.endsWith("#PasswordDigest");
        if (!digest) return userOk & MiroirService.constantTimeEquals(r.password, login.password);
        if (r.nonce == null || r.created == null) return false;
        Long created = parseTime(r.created);
        if (created == null || Math.abs(nowMs - created) > FRESH_MS) return false;
        return userOk & MiroirService.constantTimeEquals(r.password, passwordDigest(r.nonce, r.created, login.password));
    }

    /** Base64(SHA-1(nonce + created + password)), the nonce decoded from Base64 first. */
    static String passwordDigest(String nonceBase64, String created, String password) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-1");
            sha.update(Base64.decode(nonceBase64, Base64.DEFAULT));
            sha.update(created.getBytes(StandardCharsets.UTF_8));
            sha.update(password.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(sha.digest(), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException | IllegalArgumentException e) {
            return "";
        }
    }

    static Long parseTime(String s) {
        String t = s.trim().replace("Z", "+0000").replaceAll("([+-]\\d\\d):(\\d\\d)$", "$1$2");
        for (String pattern : new String[]{"yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd'T'HH:mm:ssZ"}) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.ROOT);
                f.setLenient(false);
                return f.parse(t).getTime();
            } catch (ParseException ignored) {
                // try the next
            }
        }
        // Fractions of any length: cut to milliseconds
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*\\.\\d{3})\\d+(.*)$").matcher(t);
        return m.matches() ? parseTime(m.group(1) + m.group(2)) : null;
    }

    // ---- Device service ------------------------------------------------------------------------

    private static String deviceAction(String action, String base, String host, Device d) {
        String dev = base + "/onvif/device_service", media = base + "/onvif/media_service";
        switch (action) {
            case "GetSystemDateAndTime": {
                Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT);
                return "<tds:GetSystemDateAndTimeResponse><tds:SystemDateAndTime>"
                    + "<tt:DateTimeType>NTP</tt:DateTimeType><tt:DaylightSavings>false</tt:DaylightSavings>"
                    + "<tt:TimeZone><tt:TZ>UTC0</tt:TZ></tt:TimeZone><tt:UTCDateTime>"
                    + "<tt:Time><tt:Hour>" + c.get(Calendar.HOUR_OF_DAY) + "</tt:Hour><tt:Minute>" + c.get(Calendar.MINUTE)
                    + "</tt:Minute><tt:Second>" + c.get(Calendar.SECOND) + "</tt:Second></tt:Time>"
                    + "<tt:Date><tt:Year>" + c.get(Calendar.YEAR) + "</tt:Year><tt:Month>" + (c.get(Calendar.MONTH) + 1)
                    + "</tt:Month><tt:Day>" + c.get(Calendar.DAY_OF_MONTH) + "</tt:Day></tt:Date>"
                    + "</tt:UTCDateTime></tds:SystemDateAndTime></tds:GetSystemDateAndTimeResponse>";
            }
            case "GetCapabilities":
                return "<tds:GetCapabilitiesResponse><tds:Capabilities>"
                    + "<tt:Device><tt:XAddr>" + xml(dev) + "</tt:XAddr>"
                    + "<tt:Network><tt:IPFilter>false</tt:IPFilter><tt:ZeroConfiguration>false</tt:ZeroConfiguration>"
                    + "<tt:IPVersion6>false</tt:IPVersion6><tt:DynDNS>false</tt:DynDNS></tt:Network>"
                    + "<tt:System><tt:DiscoveryResolve>false</tt:DiscoveryResolve><tt:DiscoveryBye>true</tt:DiscoveryBye>"
                    + "<tt:RemoteDiscovery>false</tt:RemoteDiscovery><tt:SystemBackup>false</tt:SystemBackup>"
                    + "<tt:SystemLogging>false</tt:SystemLogging><tt:FirmwareUpgrade>false</tt:FirmwareUpgrade>"
                    + "<tt:SupportedVersions><tt:Major>2</tt:Major><tt:Minor>5</tt:Minor></tt:SupportedVersions></tt:System>"
                    + "</tt:Device>"
                    + "<tt:Media><tt:XAddr>" + xml(media) + "</tt:XAddr>"
                    + "<tt:StreamingCapabilities><tt:RTPMulticast>false</tt:RTPMulticast><tt:RTP_TCP>true</tt:RTP_TCP>"
                    + "<tt:RTP_RTSP_TCP>true</tt:RTP_RTSP_TCP></tt:StreamingCapabilities></tt:Media>"
                    + "</tds:Capabilities></tds:GetCapabilitiesResponse>";
            case "GetServices":
                return "<tds:GetServicesResponse>"
                    + service("http://www.onvif.org/ver10/device/wsdl", dev)
                    + service(NS_MEDIA, media)
                    + "</tds:GetServicesResponse>";
            case "GetServiceCapabilities":
                return "<tds:GetServiceCapabilitiesResponse><tds:Capabilities>"
                    + "<tds:Network IPFilter=\"false\" ZeroConfiguration=\"false\" IPVersion6=\"false\" DynDNS=\"false\"/>"
                    + "<tds:Security UsernameToken=\"true\" HttpDigest=\"false\"/>"
                    + "<tds:System DiscoveryResolve=\"false\" DiscoveryBye=\"true\" RemoteDiscovery=\"false\""
                    + " SystemBackup=\"false\" SystemLogging=\"false\" FirmwareUpgrade=\"false\"/>"
                    + "</tds:Capabilities></tds:GetServiceCapabilitiesResponse>";
            case "GetDeviceInformation":
                return "<tds:GetDeviceInformationResponse><tds:Manufacturer>Miroir</tds:Manufacturer>"
                    + "<tds:Model>" + xml(d.model()) + "</tds:Model><tds:FirmwareVersion>" + xml(d.version())
                    + "</tds:FirmwareVersion><tds:SerialNumber>" + xml(d.deviceId())
                    + "</tds:SerialNumber><tds:HardwareId>" + xml(d.model()) + "</tds:HardwareId></tds:GetDeviceInformationResponse>";
            case "GetScopes": {
                StringBuilder b = new StringBuilder("<tds:GetScopesResponse>");
                for (String s : WsDiscovery.scopes(d.model()).split(" ")) {
                    b.append("<tds:Scopes><tt:ScopeDef>Fixed</tt:ScopeDef><tt:ScopeItem>").append(xml(s)).append("</tt:ScopeItem></tds:Scopes>");
                }
                return b.append("</tds:GetScopesResponse>").toString();
            }
            case "GetNetworkInterfaces":
                return "<tds:GetNetworkInterfacesResponse><tds:NetworkInterfaces token=\"wlan0\"><tt:Enabled>true</tt:Enabled>"
                    + "<tt:Info><tt:Name>wlan0</tt:Name><tt:HwAddress>" + pseudoMac(d.deviceId()) + "</tt:HwAddress><tt:MTU>1500</tt:MTU></tt:Info>"
                    + "<tt:IPv4><tt:Enabled>true</tt:Enabled><tt:Config><tt:Manual><tt:Address>" + xml(hostPart(host).replaceAll("[\\[\\]]", ""))
                    + "</tt:Address><tt:PrefixLength>24</tt:PrefixLength></tt:Manual><tt:DHCP>true</tt:DHCP></tt:Config></tt:IPv4>"
                    + "</tds:NetworkInterfaces></tds:GetNetworkInterfacesResponse>";
            case "GetHostname":
                return "<tds:GetHostnameResponse><tds:HostnameInformation><tt:FromDHCP>false</tt:FromDHCP>"
                    + "<tt:Name>miroir</tt:Name></tds:HostnameInformation></tds:GetHostnameResponse>";
            case "GetDNS":
                return "<tds:GetDNSResponse><tds:DNSInformation><tt:FromDHCP>true</tt:FromDHCP></tds:DNSInformation></tds:GetDNSResponse>";
            case "GetNTP":
                return "<tds:GetNTPResponse><tds:NTPInformation><tt:FromDHCP>true</tt:FromDHCP></tds:NTPInformation></tds:GetNTPResponse>";
            case "GetEndpointReference":
                return "<tds:GetEndpointReferenceResponse><tds:GUID>urn:uuid:" + xml(d.deviceId()) + "</tds:GUID></tds:GetEndpointReferenceResponse>";
            default:
                return null;
        }
    }

    private static String service(String namespace, String xaddr) {
        return "<tds:Service><tds:Namespace>" + namespace + "</tds:Namespace><tds:XAddr>" + xml(xaddr) + "</tds:XAddr>"
            + "<tds:Version><tt:Major>2</tt:Major><tt:Minor>5</tt:Minor></tds:Version></tds:Service>";
    }

    // ---- Media service -------------------------------------------------------------------------

    private static String mediaAction(String action, String base, String host, Device d) {
        switch (action) {
            case "GetServiceCapabilities":
                return "<trt:GetServiceCapabilitiesResponse><trt:Capabilities SnapshotUri=\"true\" Rotation=\"false\">"
                    + "<trt:ProfileCapabilities MaximumNumberOfProfiles=\"1\"/>"
                    + "<trt:StreamingCapabilities RTPMulticast=\"false\" RTP_TCP=\"true\" RTP_RTSP_TCP=\"true\"/>"
                    + "</trt:Capabilities></trt:GetServiceCapabilitiesResponse>";
            case "GetProfiles":
                return "<trt:GetProfilesResponse>" + profile("trt:Profiles", d) + "</trt:GetProfilesResponse>";
            case "GetProfile":
                return "<trt:GetProfileResponse>" + profile("trt:Profile", d) + "</trt:GetProfileResponse>";
            case "GetVideoSources":
                return "<trt:GetVideoSourcesResponse><trt:VideoSources token=\"screen\"><tt:Framerate>" + d.fps() + "</tt:Framerate>"
                    + "<tt:Resolution><tt:Width>" + d.width() + "</tt:Width><tt:Height>" + d.height() + "</tt:Height></tt:Resolution>"
                    + "</trt:VideoSources></trt:GetVideoSourcesResponse>";
            case "GetVideoSourceConfigurations":
            case "GetCompatibleVideoSourceConfigurations":
                return "<trt:" + action + "Response>" + sourceConfig("trt:Configurations", d) + "</trt:" + action + "Response>";
            case "GetVideoSourceConfiguration":
                return "<trt:GetVideoSourceConfigurationResponse>" + sourceConfig("trt:Configuration", d) + "</trt:GetVideoSourceConfigurationResponse>";
            case "GetVideoEncoderConfigurations":
            case "GetCompatibleVideoEncoderConfigurations":
                return "<trt:" + action + "Response>" + encoderConfig("trt:Configurations", d) + "</trt:" + action + "Response>";
            case "GetVideoEncoderConfiguration":
                return "<trt:GetVideoEncoderConfigurationResponse>" + encoderConfig("trt:Configuration", d) + "</trt:GetVideoEncoderConfigurationResponse>";
            case "GetVideoEncoderConfigurationOptions": {
                String res = "<tt:ResolutionsAvailable><tt:Width>" + d.width() + "</tt:Width><tt:Height>" + d.height() + "</tt:Height></tt:ResolutionsAvailable>";
                String fps = "<tt:FrameRateRange><tt:Min>1</tt:Min><tt:Max>" + Math.max(1, d.fps()) + "</tt:Max></tt:FrameRateRange>"
                    + "<tt:EncodingIntervalRange><tt:Min>1</tt:Min><tt:Max>1</tt:Max></tt:EncodingIntervalRange>";
                return "<trt:GetVideoEncoderConfigurationOptionsResponse><trt:Options>"
                    + "<tt:QualityRange><tt:Min>10</tt:Min><tt:Max>100</tt:Max></tt:QualityRange>"
                    + (d.h264()
                        ? "<tt:H264>" + res + "<tt:GovLengthRange><tt:Min>1</tt:Min><tt:Max>" + govLength(d) + "</tt:Max></tt:GovLengthRange>" + fps
                            + "<tt:H264ProfilesSupported>" + h264Profile(d) + "</tt:H264ProfilesSupported></tt:H264>"
                        : "<tt:JPEG>" + res + fps + "</tt:JPEG>")
                    + "</trt:Options></trt:GetVideoEncoderConfigurationOptionsResponse>";
            }
            // No sound in ONVIF terms: it only knows G.711, G.726 and AAC. The RTSP description has it all the same
            case "GetAudioSources":
            case "GetAudioSourceConfigurations":
            case "GetAudioEncoderConfigurations":
            case "GetCompatibleAudioSourceConfigurations":
            case "GetCompatibleAudioEncoderConfigurations":
            case "GetAudioOutputs":
            case "GetMetadataConfigurations":
            case "GetCompatibleMetadataConfigurations":
            case "GetVideoAnalyticsConfigurations":
                return "<trt:" + action + "Response/>";
            case "GetStreamUri":
                return "<trt:GetStreamUriResponse>" + mediaUri(streamUri(base, host, d)) + "</trt:GetStreamUriResponse>";
            case "GetSnapshotUri":
                return "<trt:GetSnapshotUriResponse>" + mediaUri(base + "/snapshot.jpg") + "</trt:GetSnapshotUriResponse>";
            case "SetSynchronizationPoint":
                return "<trt:SetSynchronizationPointResponse/>";
            default:
                return null;
        }
    }

    /** RTSP when it's on; otherwise the HTTP stream the session makes. Never with the login in it. */
    static String streamUri(String base, String host, Device d) {
        if (d.rtspPort() > 0) return "rtsp://" + hostPart(host) + ":" + d.rtspPort() + "/live";
        return base + (d.h264() ? "/video.mp4" : "/stream");
    }

    private static String mediaUri(String uri) {
        return "<trt:MediaUri><tt:Uri>" + xml(uri) + "</tt:Uri><tt:InvalidAfterConnect>false</tt:InvalidAfterConnect>"
            + "<tt:InvalidAfterReboot>false</tt:InvalidAfterReboot><tt:Timeout>PT60S</tt:Timeout></trt:MediaUri>";
    }

    private static String profile(String tag, Device d) {
        return "<" + tag + " token=\"main\" fixed=\"true\"><tt:Name>main</tt:Name>"
            + sourceConfig("tt:VideoSourceConfiguration", d)
            + encoderConfig("tt:VideoEncoderConfiguration", d)
            + "</" + tag + ">";
    }

    private static String sourceConfig(String tag, Device d) {
        return "<" + tag + " token=\"screen_config\"><tt:Name>screen</tt:Name><tt:UseCount>1</tt:UseCount>"
            + "<tt:SourceToken>screen</tt:SourceToken>"
            + "<tt:Bounds x=\"0\" y=\"0\" width=\"" + d.width() + "\" height=\"" + d.height() + "\"/></" + tag + ">";
    }

    private static String encoderConfig(String tag, Device d) {
        return "<" + tag + " token=\"encoder\"><tt:Name>" + (d.h264() ? "H.264" : "MJPEG") + "</tt:Name><tt:UseCount>1</tt:UseCount>"
            + "<tt:Encoding>" + (d.h264() ? "H264" : "JPEG") + "</tt:Encoding>"
            + "<tt:Resolution><tt:Width>" + d.width() + "</tt:Width><tt:Height>" + d.height() + "</tt:Height></tt:Resolution>"
            + "<tt:Quality>" + d.quality() + "</tt:Quality>"
            + "<tt:RateControl><tt:FrameRateLimit>" + d.fps() + "</tt:FrameRateLimit><tt:EncodingInterval>1</tt:EncodingInterval>"
            + "<tt:BitrateLimit>" + d.bitrateKbps() + "</tt:BitrateLimit></tt:RateControl>"
            + (d.h264() ? "<tt:H264><tt:GovLength>" + govLength(d) + "</tt:GovLength><tt:H264Profile>" + h264Profile(d) + "</tt:H264Profile></tt:H264>" : "")
            + "<tt:Multicast><tt:Address><tt:Type>IPv4</tt:Type><tt:IPv4Address>0.0.0.0</tt:IPv4Address></tt:Address>"
            + "<tt:Port>0</tt:Port><tt:TTL>1</tt:TTL><tt:AutoStart>false</tt:AutoStart></tt:Multicast>"
            + "<tt:SessionTimeout>PT60S</tt:SessionTimeout></" + tag + ">";
    }

    /** The encoder makes a keyframe every 2 seconds. */
    private static int govLength(Device d) { return Math.max(1, 2 * d.fps()); }

    private static String h264Profile(Device d) {
        switch (d.h264Profile()) {
            case 77:  return "Main";
            case 88:  return "Extended";
            case 100: return "High";
            default:  return "Baseline";
        }
    }

    // ---- SOAP ----------------------------------------------------------------------------------

    static String envelope(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\""
            + " xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\""
            + " xmlns:trt=\"" + NS_MEDIA + "\""
            + " xmlns:tt=\"http://www.onvif.org/ver10/schema\""
            + " xmlns:ter=\"http://www.onvif.org/ver10/error\">"
            + "<s:Body>" + body + "</s:Body></s:Envelope>";
    }

    /** SOAP 1.2 over HTTP: 400 for the sender's mistake, 500 for what the phone can't do. */
    static Response fault(boolean receiver, String subcode, String reason) {
        return new Response(receiver ? 500 : 400, envelope("<s:Fault><s:Code><s:Value>" + (receiver ? "s:Receiver" : "s:Sender")
            + "</s:Value><s:Subcode><s:Value>" + subcode + "</s:Value></s:Subcode></s:Code>"
            + "<s:Reason><s:Text xml:lang=\"en\">" + xml(reason) + "</s:Text></s:Reason></s:Fault>"));
    }

    static String xml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** A scope is a URI: letters, digits and a few safe signs only. */
    static String scopeSafe(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** The host from a Host header: without the port, IPv6 kept in brackets. */
    static String hostPart(String host) {
        if (host == null || host.isEmpty()) return "127.0.0.1";
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end > 0 ? host.substring(0, end + 1) : host;
        }
        int colon = host.indexOf(':');
        return colon >= 0 ? host.substring(0, colon) : host;
    }

    /** A stable, locally administered MAC from the device id: Android hides the real one from apps. */
    static String pseudoMac(String deviceId) {
        byte[] h;
        try {
            h = MessageDigest.getInstance("SHA-1").digest(deviceId.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            h = new byte[6];
        }
        h[0] = (byte) ((h[0] & 0xfc) | 0x02);
        return String.format(Locale.ROOT, "%02x:%02x:%02x:%02x:%02x:%02x", h[0], h[1], h[2], h[3], h[4], h[5]);
    }
}
