package com.miroir;

import com.miroir.core.AuthLimiter;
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
        /** RTSP is on, on the web port. */
        boolean rtsp();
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
        com.miroir.core.Login login();
        AuthLimiter limiter();
        String deviceId();
        String model();
        String version();

        // ---- What an NVR may do: all off unless the phone says so ----

        /** "Let the NVR control the camera" is on: imaging and zoom are offered. */
        default boolean nvrControl() { return false; }
        /** Motion detection is on: the events service is offered. */
        default boolean motionDetection() { return false; }
        default OnvifEvents events() { return null; }
        /** Starts the stream again, as the camera's "reboot". */
        default void restart() {}
        default boolean timestamp() { return false; }
        default void setTimestamp(boolean on) {}
        /** Home Assistant's Wiper switch: a privacy pause of the stream and of motion detection. */
        default void setPaused(boolean on) {}
        /** A camera is in the stream, so torch, focus and zoom mean something. */
        default boolean cameraOn() { return false; }
        default boolean torch() { return false; }
        /** False if the lens has no light. */
        default boolean setTorch(boolean on) { return false; }
        default boolean autoFocus() { return true; }
        default void setAutoFocus(boolean on) {}
        /** The zoom, 0 (widest) to 1 (closest). */
        default float zoom() { return 0; }
        default void setZoom(float z) {}
        /** Zooms at {@code speed} of the whole range a second (negative: out), for at most {@code ms}. */
        default void zoomMove(float speed, long ms) {}
        default void zoomStop() {}
    }

    static final class Response {
        final int status;
        final String body;
        Response(int status, String body) { this.status = status; this.body = body; }
    }

    static final String CONTENT_TYPE = "application/soap+xml; charset=utf-8";
    private static final String NS_MEDIA = "http://www.onvif.org/ver10/media/wsdl";
    private static final String NS_IMAGING = "http://www.onvif.org/ver20/imaging/wsdl";
    private static final String NS_PTZ = "http://www.onvif.org/ver20/ptz/wsdl";
    private static final String NS_EVENTS = "http://www.onvif.org/ver10/events/wsdl";
    private static final String NS_WSNT = "http://docs.oasis-open.org/wsn/b-2";
    /** Where a subscription lives: the client sends its pulls, renewals and goodbyes there. */
    static final String EVENTS_PATH = "/onvif/events/";
    /** Clocks may differ: a login made this long ago, or ahead, still counts. */
    private static final long FRESH_MS = 5 * 60_000;

    /** Answered to anyone: clients need them to learn the clock and the services before logging in. */
    private static final Set<String> OPEN = new HashSet<>(Arrays.asList(
        "GetSystemDateAndTime", "GetCapabilities", "GetServices", "GetServiceCapabilities", "GetEndpointReference"));

    private Onvif() {}

    /** The request as far as we need it: the action, its namespace, the values in it, and the login. */
    static final class Request {
        String action = "", namespace = "";
        String user, password, passwordType, nonce, created;
        /**
         * What the action holds, by path below it: "ImagingSettings/IrCutFilter" for an element's
         * text, "Translation/Zoom@x" for an attribute. The first of each path is kept.
         */
        final Map<String, String> values = new java.util.HashMap<>();

        String value(String path) { return values.get(path); }
    }

    static Request parse(String body) {
        Request r = new Request();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
            p.setInput(new StringReader(body));
            boolean inBody = false;
            String text = null;
            java.util.ArrayDeque<String> path = null;
            for (int e = p.getEventType(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (path != null) {
                    if (e == XmlPullParser.START_TAG) {
                        String at = path.isEmpty() ? p.getName() : path.peekLast() + "/" + p.getName();
                        path.addLast(at);
                        for (int i = 0; i < p.getAttributeCount(); i++) {
                            firstValue(r.values, at + "@" + p.getAttributeName(i), p.getAttributeValue(i));
                        }
                        text = null;
                    } else if (e == XmlPullParser.TEXT) {
                        text = p.getText();
                    } else if (e == XmlPullParser.END_TAG) {
                        if (path.isEmpty()) return r;
                        String at = path.pollLast();
                        if (text != null && !text.trim().isEmpty()) firstValue(r.values, at, text.trim());
                        text = null;
                    }
                    continue;
                }
                if (e == XmlPullParser.START_TAG) {
                    String name = p.getName();
                    if (inBody) {
                        r.action = name;
                        r.namespace = p.getNamespace();
                        path = new java.util.ArrayDeque<>();
                        continue;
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
    static Response handle(String path, String body, Map<String, String> headers, String host, String clientKey, Device d) {
        Request r = parse(body);
        if (r.action.isEmpty()) return fault(false, "ter:WellFormed", "Not a SOAP request");
        if (!OPEN.contains(r.action) && !authorized(r, headers, clientKey, d)) {
            return fault(false, "ter:NotAuthorized", "Sender not authorized");
        }
        String base = d.scheme() + "://" + hostPart(host) + ":" + d.httpPort();
        String ns = r.namespace == null ? "" : r.namespace;
        String out;
        try {
            if (path != null && path.startsWith(EVENTS_PATH)) {
                return subscriptionAction(r, path.substring(EVENTS_PATH.length()), d);
            } else if (NS_MEDIA.equals(ns)) {
                out = mediaAction(r.action, base, host, d);
            } else if (NS_IMAGING.equals(ns)) {
                if (!d.nvrControl()) return notOffered(r);
                Response refused = imagingRefused(r, d);
                if (refused != null) return refused;
                out = imagingAction(r, d);
            } else if (NS_PTZ.equals(ns)) {
                if (!d.nvrControl()) return notOffered(r);
                Response refused = ptzRefused(r, d);
                if (refused != null) return refused;
                out = ptzAction(r, d);
            } else if (NS_EVENTS.equals(ns) || NS_WSNT.equals(ns)) {
                if (!d.motionDetection() || d.events() == null) return notOffered(r);
                return eventsAction(r, base, d);
            } else {
                out = deviceAction(r, base, host, d);
            }
        } catch (NumberFormatException e) {
            return fault(false, "ter:InvalidArgVal", "Not a number in " + r.action);
        }
        if (out == null) return notOffered(r);
        return new Response(200, envelope(out));
    }

    private static Response notOffered(Request r) {
        return fault(true, "ter:ActionNotSupported", "Not supported: " + r.action);
    }

    // ---- Login ---------------------------------------------------------------------------------

    private static boolean authorized(Request r, Map<String, String> headers, String clientKey, Device d) {
        com.miroir.core.Login login = d.login();
        if (login == null) return true;
        AuthLimiter limiter = d.limiter();
        if (limiter.blockedMs(clientKey) > 0) return false;
        String http = headers.get("authorization");
        String tried = r.password != null ? r.user + ":" + r.password : http;
        boolean ok = (r.password != null && tokenOk(r, login, System.currentTimeMillis()))
            || (http != null && http.regionMatches(true, 0, "Basic ", 0, 6) && com.miroir.core.Login.credentialsOk(http, "POST", login, ""));
        if (ok) limiter.right(clientKey);
        else if (tried != null) limiter.wrong(clientKey, tried);
        return ok;
    }

    /** A WS-Security UsernameToken: the password as is, or digested with the nonce and the time. */
    static boolean tokenOk(Request r, com.miroir.core.Login login, long nowMs) {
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

    private static String deviceAction(Request r, String base, String host, Device d) {
        String action = r.action;
        String dev = base + "/onvif/device_service", media = base + "/onvif/media_service";
        switch (action) {
            case "SystemReboot":
                if (!d.nvrControl()) return null;
                d.restart();
                return "<tds:SystemRebootResponse><tds:Message>Restarting the stream</tds:Message></tds:SystemRebootResponse>";
            case "SetSystemDateAndTime":
                // The phone keeps its own time: the button puts the date and time in the picture, or takes it away
                if (!d.nvrControl()) return null;
                d.setTimestamp(!d.timestamp());
                return "<tds:SetSystemDateAndTimeResponse/>";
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
                    + (d.motionDetection() ? "<tt:Events><tt:XAddr>" + xml(base + "/onvif/events_service") + "</tt:XAddr>"
                        + "<tt:WSSubscriptionPolicySupport>false</tt:WSSubscriptionPolicySupport>"
                        + "<tt:WSPullPointSupport>true</tt:WSPullPointSupport>"
                        + "<tt:WSPausableSubscriptionManagerInterfaceSupport>false</tt:WSPausableSubscriptionManagerInterfaceSupport>"
                        + "</tt:Events>" : "")
                    + (d.nvrControl() ? "<tt:Imaging><tt:XAddr>" + xml(base + "/onvif/imaging_service") + "</tt:XAddr></tt:Imaging>" : "")
                    + "<tt:Media><tt:XAddr>" + xml(media) + "</tt:XAddr>"
                    + "<tt:StreamingCapabilities><tt:RTPMulticast>false</tt:RTPMulticast><tt:RTP_TCP>true</tt:RTP_TCP>"
                    + "<tt:RTP_RTSP_TCP>true</tt:RTP_RTSP_TCP></tt:StreamingCapabilities></tt:Media>"
                    + (d.nvrControl() ? "<tt:PTZ><tt:XAddr>" + xml(base + "/onvif/ptz_service") + "</tt:XAddr></tt:PTZ>" : "")
                    + "</tds:Capabilities></tds:GetCapabilitiesResponse>";
            case "GetServices":
                return "<tds:GetServicesResponse>"
                    + service("http://www.onvif.org/ver10/device/wsdl", dev)
                    + service(NS_MEDIA, media)
                    + (d.motionDetection() ? service(NS_EVENTS, base + "/onvif/events_service") : "")
                    + (d.nvrControl() ? service(NS_IMAGING, base + "/onvif/imaging_service") + service(NS_PTZ, base + "/onvif/ptz_service") : "")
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
        if (d.rtsp()) return "rtsp://" + hostPart(host) + ":" + d.httpPort() + "/live";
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
            + (d.nvrControl() ? ptzConfig("tt:PTZConfiguration") : "")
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

    // ---- Imaging service: the flashlight (an IR lamp to ONVIF) and autofocus ---------------------

    private static Response imagingRefused(Request r, Device d) {
        if (!r.action.equals("SetImagingSettings")) return null;
        if (!d.cameraOn()) return fault(true, "ter:ActionNotSupported", "No camera in the stream: turn it on in Miroir");
        return null;
    }

    private static String imagingAction(Request r, Device d) {
        switch (r.action) {
            case "GetServiceCapabilities":
                return "<timg:GetServiceCapabilitiesResponse><timg:Capabilities ImageStabilization=\"false\"/></timg:GetServiceCapabilitiesResponse>";
            case "GetImagingSettings":
                return "<timg:GetImagingSettingsResponse><timg:ImagingSettings>"
                    + "<tt:Focus><tt:AutoFocusMode>" + (d.autoFocus() ? "AUTO" : "MANUAL") + "</tt:AutoFocusMode></tt:Focus>"
                    + "<tt:IrCutFilter>" + (d.torch() ? "OFF" : "ON") + "</tt:IrCutFilter>"
                    + "</timg:ImagingSettings></timg:GetImagingSettingsResponse>";
            case "SetImagingSettings": {
                // An IR cut filter taken away is how cameras turn their night light on
                String ir = r.value("ImagingSettings/IrCutFilter");
                if (ir != null) d.setTorch(ir.equalsIgnoreCase("OFF"));
                String focus = r.value("ImagingSettings/Focus/AutoFocusMode");
                if (focus != null) d.setAutoFocus(!focus.equalsIgnoreCase("MANUAL"));
                return "<timg:SetImagingSettingsResponse/>";
            }
            case "GetOptions":
                return "<timg:GetOptionsResponse><timg:ImagingOptions>"
                    + "<tt:Focus><tt:AutoFocusModes>AUTO</tt:AutoFocusModes><tt:AutoFocusModes>MANUAL</tt:AutoFocusModes></tt:Focus>"
                    + "<tt:IrCutFilterModes>ON</tt:IrCutFilterModes><tt:IrCutFilterModes>OFF</tt:IrCutFilterModes>"
                    + "</timg:ImagingOptions></timg:GetOptionsResponse>";
            case "GetMoveOptions":
                return "<timg:GetMoveOptionsResponse><timg:MoveOptions/></timg:GetMoveOptionsResponse>";
            default:
                return null;
        }
    }

    // ---- PTZ service: zoom only, pan and tilt are taken and left alone -------------------------

    private static final String SPACES = "http://www.onvif.org/ver10/tptz/";
    private static final String PT_POSITION = SPACES + "PanTiltSpaces/PositionGenericSpace";
    private static final String Z_POSITION = SPACES + "ZoomSpaces/PositionGenericSpace";
    private static final String PT_TRANSLATION = SPACES + "PanTiltSpaces/TranslationGenericSpace";
    private static final String Z_TRANSLATION = SPACES + "ZoomSpaces/TranslationGenericSpace";
    private static final String PT_VELOCITY = SPACES + "PanTiltSpaces/VelocityGenericSpace";
    private static final String Z_VELOCITY = SPACES + "ZoomSpaces/VelocityGenericSpace";
    private static final String PT_SPEED = SPACES + "PanTiltSpaces/GenericSpeedSpace";
    private static final String Z_SPEED = SPACES + "ZoomSpaces/ZoomGenericSpeedSpace";
    /** The longest a continuous zoom runs without a stop: some clients never send one for zoom. */
    static final long ZOOM_RUN_MS = 1_000;

    private static Response ptzRefused(Request r, Device d) {
        boolean move = r.action.endsWith("Move") || r.action.equals("GotoHomePosition");
        if (move && !d.cameraOn()) return fault(true, "ter:ActionNotSupported", "No camera in the stream: turn it on in Miroir");
        return null;
    }

    private static String ptzAction(Request r, Device d) {
        switch (r.action) {
            case "GetServiceCapabilities":
                return "<tptz:GetServiceCapabilitiesResponse><tptz:Capabilities EFlip=\"false\" Reverse=\"false\""
                    + " GetCompatibleConfigurations=\"false\" MoveStatus=\"true\" StatusPosition=\"true\"/></tptz:GetServiceCapabilitiesResponse>";
            case "GetNodes":
                return "<tptz:GetNodesResponse>" + ptzNode("tptz:PTZNode") + "</tptz:GetNodesResponse>";
            case "GetNode":
                return "<tptz:GetNodeResponse>" + ptzNode("tptz:PTZNode") + "</tptz:GetNodeResponse>";
            case "GetConfigurations":
                return "<tptz:GetConfigurationsResponse>" + ptzConfig("tptz:PTZConfiguration") + "</tptz:GetConfigurationsResponse>";
            case "GetConfiguration":
                return "<tptz:GetConfigurationResponse>" + ptzConfig("tptz:PTZConfiguration") + "</tptz:GetConfigurationResponse>";
            case "GetConfigurationOptions":
                return "<tptz:GetConfigurationOptionsResponse><tptz:PTZConfigurationOptions>" + ptzSpaces("tt:Spaces")
                    + "<tt:PTZTimeout><tt:Min>PT1S</tt:Min><tt:Max>PT10S</tt:Max></tt:PTZTimeout>"
                    + "</tptz:PTZConfigurationOptions></tptz:GetConfigurationOptionsResponse>";
            case "GetPresets":
                return "<tptz:GetPresetsResponse/>";
            case "GetStatus":
                return "<tptz:GetStatusResponse><tptz:PTZStatus><tt:Position>"
                    + "<tt:PanTilt x=\"0\" y=\"0\" space=\"" + PT_POSITION + "\"/>"
                    + "<tt:Zoom x=\"" + number(d.zoom()) + "\" space=\"" + Z_POSITION + "\"/></tt:Position>"
                    + "<tt:MoveStatus><tt:PanTilt>IDLE</tt:PanTilt><tt:Zoom>IDLE</tt:Zoom></tt:MoveStatus>"
                    + "<tt:UtcTime>" + OnvifEvents.time(System.currentTimeMillis()) + "</tt:UtcTime>"
                    + "</tptz:PTZStatus></tptz:GetStatusResponse>";
            case "AbsoluteMove": {
                String z = r.value("Position/Zoom@x");
                if (z != null) d.setZoom(clamp(Float.parseFloat(z)));
                return "<tptz:AbsoluteMoveResponse/>";
            }
            case "RelativeMove": {
                String z = r.value("Translation/Zoom@x");
                if (z != null) d.setZoom(clamp(d.zoom() + Float.parseFloat(z)));
                return "<tptz:RelativeMoveResponse/>";
            }
            case "ContinuousMove": {
                String z = r.value("Velocity/Zoom@x");
                if (z != null) {
                    long asked = OnvifEvents.spanMs(r.value("Timeout"), System.currentTimeMillis());
                    d.zoomMove(Math.max(-1f, Math.min(1f, Float.parseFloat(z))), asked > 0 ? Math.min(asked, ZOOM_RUN_MS) : ZOOM_RUN_MS);
                }
                return "<tptz:ContinuousMoveResponse/>";
            }
            case "Stop":
                d.zoomStop();
                return "<tptz:StopResponse/>";
            case "GotoHomePosition":
                d.setZoom(0);
                return "<tptz:GotoHomePositionResponse/>";
            case "SendAuxiliaryCommand": {
                // Home Assistant gives every PTZ camera a Wiper switch, and PTZ is its only way to zoom:
                // on a phone the wiper pauses the stream, for privacy
                String aux = r.value("AuxiliaryData");
                if ("tt:Wiper|On".equals(aux)) d.setPaused(true);
                else if ("tt:Wiper|Off".equals(aux)) d.setPaused(false);
                else return null;
                return "<tptz:SendAuxiliaryCommandResponse><tptz:AuxiliaryResponse>" + xml(aux)
                    + "</tptz:AuxiliaryResponse></tptz:SendAuxiliaryCommandResponse>";
            }
            default:
                // Presets: nothing on a phone for them
                return null;
        }
    }

    /** The first of a name counts (Map.putIfAbsent needs Android 7). */
    private static void firstValue(java.util.Map<String, String> values, String key, String value) {
        if (!values.containsKey(key)) values.put(key, value);
    }

    static float clamp(float z) {
        return Float.isNaN(z) ? 0 : Math.max(0f, Math.min(1f, z));
    }

    private static String number(float f) {
        return String.format(Locale.ROOT, "%.3f", f);
    }

    private static String range(String uri, boolean y) {
        String min = uri.contains("Velocity") || uri.contains("Translation") ? "-1" : "0";
        if (uri.contains("PanTilt")) min = "-1";
        return "<tt:URI>" + uri + "</tt:URI><tt:XRange><tt:Min>" + min + "</tt:Min><tt:Max>1</tt:Max></tt:XRange>"
            + (y ? "<tt:YRange><tt:Min>-1</tt:Min><tt:Max>1</tt:Max></tt:YRange>" : "");
    }

    private static String ptzSpaces(String tag) {
        return "<" + tag + ">"
            + "<tt:AbsolutePanTiltPositionSpace>" + range(PT_POSITION, true) + "</tt:AbsolutePanTiltPositionSpace>"
            + "<tt:AbsoluteZoomPositionSpace>" + range(Z_POSITION, false) + "</tt:AbsoluteZoomPositionSpace>"
            + "<tt:RelativePanTiltTranslationSpace>" + range(PT_TRANSLATION, true) + "</tt:RelativePanTiltTranslationSpace>"
            + "<tt:RelativeZoomTranslationSpace>" + range(Z_TRANSLATION, false) + "</tt:RelativeZoomTranslationSpace>"
            + "<tt:ContinuousPanTiltVelocitySpace>" + range(PT_VELOCITY, true) + "</tt:ContinuousPanTiltVelocitySpace>"
            + "<tt:ContinuousZoomVelocitySpace>" + range(Z_VELOCITY, false) + "</tt:ContinuousZoomVelocitySpace>"
            + "<tt:PanTiltSpeedSpace><tt:URI>" + PT_SPEED + "</tt:URI><tt:XRange><tt:Min>0</tt:Min><tt:Max>1</tt:Max></tt:XRange></tt:PanTiltSpeedSpace>"
            + "<tt:ZoomSpeedSpace><tt:URI>" + Z_SPEED + "</tt:URI><tt:XRange><tt:Min>0</tt:Min><tt:Max>1</tt:Max></tt:XRange></tt:ZoomSpeedSpace>"
            + "</" + tag + ">";
    }

    private static String ptzNode(String tag) {
        return "<" + tag + " token=\"ptz\" FixedHomePosition=\"true\"><tt:Name>zoom</tt:Name>"
            + ptzSpaces("tt:SupportedPTZSpaces")
            + "<tt:MaximumNumberOfPresets>0</tt:MaximumNumberOfPresets><tt:HomeSupported>true</tt:HomeSupported>"
            + "</" + tag + ">";
    }

    /**
     * The zoom's settings in the profile. Pan and tilt are in it too: some clients (Home
     * Assistant among them) only send a move to a camera that has them.
     */
    private static String ptzConfig(String tag) {
        return "<" + tag + " token=\"ptz\"><tt:Name>zoom</tt:Name><tt:UseCount>1</tt:UseCount><tt:NodeToken>ptz</tt:NodeToken>"
            + "<tt:DefaultAbsolutePantTiltPositionSpace>" + PT_POSITION + "</tt:DefaultAbsolutePantTiltPositionSpace>"
            + "<tt:DefaultAbsoluteZoomPositionSpace>" + Z_POSITION + "</tt:DefaultAbsoluteZoomPositionSpace>"
            + "<tt:DefaultRelativePanTiltTranslationSpace>" + PT_TRANSLATION + "</tt:DefaultRelativePanTiltTranslationSpace>"
            + "<tt:DefaultRelativeZoomTranslationSpace>" + Z_TRANSLATION + "</tt:DefaultRelativeZoomTranslationSpace>"
            + "<tt:DefaultContinuousPanTiltVelocitySpace>" + PT_VELOCITY + "</tt:DefaultContinuousPanTiltVelocitySpace>"
            + "<tt:DefaultContinuousZoomVelocitySpace>" + Z_VELOCITY + "</tt:DefaultContinuousZoomVelocitySpace>"
            + "<tt:DefaultPTZSpeed><tt:PanTilt x=\"1\" y=\"1\" space=\"" + PT_SPEED + "\"/><tt:Zoom x=\"1\" space=\"" + Z_SPEED + "\"/></tt:DefaultPTZSpeed>"
            + "<tt:DefaultPTZTimeout>PT1S</tt:DefaultPTZTimeout>"
            + "<tt:ZoomLimits><tt:Range><tt:URI>" + Z_POSITION + "</tt:URI><tt:XRange><tt:Min>0</tt:Min><tt:Max>1</tt:Max></tt:XRange></tt:Range></tt:ZoomLimits>"
            + "</" + tag + ">";
    }

    // ---- Events service: motion, for clients that pull ----------------------------------------

    private static Response eventsAction(Request r, String base, Device d) {
        OnvifEvents events = d.events();
        long now = System.currentTimeMillis();
        switch (r.action) {
            case "GetServiceCapabilities":
                return new Response(200, envelope("<tev:GetServiceCapabilitiesResponse><tev:Capabilities"
                    + " WSSubscriptionPolicySupport=\"false\" WSPullPointSupport=\"true\""
                    + " WSPausableSubscriptionManagerInterfaceSupport=\"false\" MaxNotificationProducers=\"0\""
                    + " MaxPullPoints=\"" + OnvifEvents.MAX_SUBSCRIPTIONS + "\" PersistentNotificationStorage=\"false\"/>"
                    + "</tev:GetServiceCapabilitiesResponse>"));
            case "GetEventProperties":
                return new Response(200, envelope("<tev:GetEventPropertiesResponse>"
                    + "<tev:TopicNamespaceLocation>http://www.onvif.org/onvif/ver10/topics/topicns.xml</tev:TopicNamespaceLocation>"
                    + "<wsnt:FixedTopicSet>true</wsnt:FixedTopicSet>" + OnvifEvents.topicSet()
                    + "<wsnt:TopicExpressionDialect>http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet</wsnt:TopicExpressionDialect>"
                    + "<wsnt:TopicExpressionDialect>http://docs.oasis-open.org/wsnt/t-1/TopicExpression/ConcreteSet</wsnt:TopicExpressionDialect>"
                    + "<tev:MessageContentFilterDialect>http://www.onvif.org/ver10/tev/messageContentFilter/ItemFilter</tev:MessageContentFilterDialect>"
                    + "<tev:MessageContentSchemaLocation>http://www.onvif.org/onvif/ver10/schema/onvif.xsd</tev:MessageContentSchemaLocation>"
                    + "</tev:GetEventPropertiesResponse>"));
            case "CreatePullPointSubscription": {
                String id = events.subscribe(OnvifEvents.spanMs(r.value("InitialTerminationTime"), now), now);
                if (id == null) return fault(true, "ter:ActionNotSupported", "Too many subscriptions");
                return new Response(200, envelope("<tev:CreatePullPointSubscriptionResponse>"
                    + "<tev:SubscriptionReference><wsa:Address>" + xml(base + EVENTS_PATH + id) + "</wsa:Address></tev:SubscriptionReference>"
                    + "<wsnt:CurrentTime>" + OnvifEvents.time(now) + "</wsnt:CurrentTime>"
                    + "<wsnt:TerminationTime>" + OnvifEvents.time(events.expiresMs(id)) + "</wsnt:TerminationTime>"
                    + "</tev:CreatePullPointSubscriptionResponse>",
                    "http://www.onvif.org/ver10/events/wsdl/EventPortType/CreatePullPointSubscriptionResponse"));
            }
            default:
                // Subscribe would have the phone call the client: pulling is the way here
                return notOffered(r);
        }
    }

    /** What a client sends to its own subscription's address. */
    private static Response subscriptionAction(Request r, String id, Device d) {
        OnvifEvents events = d.events();
        if (events == null || !d.motionDetection()) return notOffered(r);
        long now = System.currentTimeMillis();
        switch (r.action) {
            case "PullMessages": {
                long wait = OnvifEvents.spanMs(r.value("Timeout"), now);
                String limit = r.value("MessageLimit");
                java.util.List<String> news;
                try {
                    news = events.pull(id, wait > 0 ? wait : 10_000, limit == null ? 10 : Integer.parseInt(limit));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    news = java.util.Collections.emptyList();
                }
                if (news == null) return noSubscription();
                long after = System.currentTimeMillis();
                StringBuilder b = new StringBuilder("<tev:PullMessagesResponse><tev:CurrentTime>").append(OnvifEvents.time(after))
                    .append("</tev:CurrentTime><tev:TerminationTime>").append(OnvifEvents.time(events.expiresMs(id)))
                    .append("</tev:TerminationTime>");
                for (String m : news) b.append(m);
                return new Response(200, envelope(b.append("</tev:PullMessagesResponse>").toString(),
                    "http://www.onvif.org/ver10/events/wsdl/PullPointSubscription/PullMessagesResponse"));
            }
            case "Renew":
                if (!events.renew(id, OnvifEvents.spanMs(r.value("TerminationTime"), now), now)) return noSubscription();
                return new Response(200, envelope("<wsnt:RenewResponse><wsnt:TerminationTime>" + OnvifEvents.time(events.expiresMs(id))
                    + "</wsnt:TerminationTime><wsnt:CurrentTime>" + OnvifEvents.time(now) + "</wsnt:CurrentTime></wsnt:RenewResponse>",
                    "http://docs.oasis-open.org/wsn/bw-2/SubscriptionManager/RenewResponse"));
            case "Unsubscribe":
                if (!events.unsubscribe(id)) return noSubscription();
                return new Response(200, envelope("<wsnt:UnsubscribeResponse/>",
                    "http://docs.oasis-open.org/wsn/bw-2/SubscriptionManager/UnsubscribeResponse"));
            case "SetSynchronizationPoint":
                if (!events.synchronize(id, now)) return noSubscription();
                return new Response(200, envelope("<tev:SetSynchronizationPointResponse/>"));
            default:
                return notOffered(r);
        }
    }

    private static Response noSubscription() {
        return fault(false, "ter:InvalidArgVal", "No such subscription: it ended or was never made");
    }

    // ---- SOAP ----------------------------------------------------------------------------------

    static String envelope(String body) { return envelope(body, null); }

    /** With {@code action} set, it goes in a WS-Addressing header, as event clients expect. */
    static String envelope(String body, String action) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<s:Envelope xmlns:s=\"http://www.w3.org/2003/05/soap-envelope\""
            + " xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\""
            + " xmlns:trt=\"" + NS_MEDIA + "\""
            + " xmlns:tt=\"http://www.onvif.org/ver10/schema\""
            + " xmlns:timg=\"" + NS_IMAGING + "\""
            + " xmlns:tptz=\"" + NS_PTZ + "\""
            + " xmlns:tev=\"" + NS_EVENTS + "\""
            + " xmlns:wsnt=\"" + NS_WSNT + "\""
            + " xmlns:wsa=\"http://www.w3.org/2005/08/addressing\""
            + " xmlns:wstop=\"http://docs.oasis-open.org/wsn/t-1\""
            + " xmlns:tns1=\"http://www.onvif.org/ver10/topics\""
            + " xmlns:xs=\"http://www.w3.org/2001/XMLSchema\""
            + " xmlns:ter=\"http://www.onvif.org/ver10/error\">"
            + (action != null ? "<s:Header><wsa:Action>" + action + "</wsa:Action></s:Header>" : "")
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
