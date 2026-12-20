package com.bkggds.vpnhostpot;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small in-app localisation layer: Vietnamese source strings with English translations. */
final class Lang {
    static final String PREF = "language";
    static final String VI = "vi";
    static final String EN = "en";

    private static final Map<String, String> EN_MAP = new HashMap<>();
    private static final Pattern IP_UNAVAILABLE = Pattern.compile("^IP (\\S+) không khả dụng trên điện thoại$");
    private static final Pattern TEST_NET_MISSING = Pattern.compile("^Mạng test (.+) không xuất hiện$");

    private Lang() {}

    private static void put(String vi, String en) {
        EN_MAP.put(vi, en);
    }

    static String get(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences("vpnhotspot", Context.MODE_PRIVATE);
            String l = p.getString(PREF, VI);
            return EN.equals(l) ? EN : VI;
        } catch (Throwable t) {
            return VI;
        }
    }

    static boolean isEnglish(Context c) {
        return EN.equals(get(c));
    }

    static void set(Context c, String lang) {
        try {
            c.getSharedPreferences("vpnhotspot", Context.MODE_PRIVATE).edit()
                    .putString(PREF, EN.equals(lang) ? EN : VI).apply();
        } catch (Throwable ignored) {}
    }

    /** Translate an exact Vietnamese UI string; unknown strings are returned unchanged. */
    static String t(Context c, String vi) {
        if (vi == null || !isEnglish(c)) return vi;
        String en = EN_MAP.get(vi);
        return en != null ? en : vi;
    }

    static String f(Context c, String viPattern, Object... args) {
        String template = t(c, viPattern);
        try {
            return String.format(Locale.US, template, args);
        } catch (Throwable t) {
            return template;
        }
    }

    /** Translate messages produced by the Shizuku service (exact or prefix matches). */
    static String dynamic(Context c, String msg) {
        if (msg == null || msg.isEmpty() || !isEnglish(c)) return msg;
        String exact = EN_MAP.get(msg);
        if (exact != null) return exact;
        Matcher m = IP_UNAVAILABLE.matcher(msg);
        if (m.matches()) return "IP " + m.group(1) + " is not available on this phone";
        m = TEST_NET_MISSING.matcher(msg);
        if (m.matches()) return "Test network " + m.group(1) + " did not appear";
        String[][] prefixes = {
                {"Lỗi: ", "Error: "},
                {"Lỗi khi dừng: ", "Error while stopping: "},
                {"Không bind được Shizuku UserService: ", "Couldn't bind Shizuku UserService: "},
                {"Phản hồi không hợp lệ: ", "Invalid response: "},
                {"Tiến trình proxy đã dừng", "Proxy process stopped"},
                {"Tiến trình datapath đã dừng", "Datapath process stopped"},
                {"Thiếu file datapath", "Missing datapath file"},
                {"datapath quá nhỏ: ", "datapath is too small: "},
                {"datapath không kết nối tới helper: ", "datapath couldn't connect to helper: "},
                {"datapath không phản hồi READY: ", "datapath didn't respond READY: "},
                {"proxy không kết nối tới helper: ", "proxy couldn't connect to helper: "},
                {"proxy không phản hồi READY: ", "proxy didn't respond READY: "},
                {"Không mở được proxy: ", "Couldn't open proxy: "},
                {"Cổng không hợp lệ", "Invalid port"},
                {"proxy chưa chạy", "proxy is not running"},
                {"test_network service không khả dụng", "test_network service unavailable"},
                {"createTunInterface thất bại: ", "createTunInterface failed: "},
                {"TUN không có tên interface", "TUN has no interface name"},
                {"TUN không có file descriptor", "TUN has no file descriptor"},
                {"ConnectivityManager không khả dụng", "ConnectivityManager unavailable"},
                {"Mạng test ", "Test network "},
                {" không xuất hiện", " did not appear"},
                {"tethering service không khả dụng", "tethering service unavailable"},
                {"Không bật được hotspot: ", "Couldn't enable hotspot: "}
        };
        for (String[] p : prefixes) {
            if (msg.startsWith(p[0])) return p[1] + msg.substring(p[0].length());
        }
        return msg;
    }

    static {
        put("Trang chủ", "Home");
        put("Proxy thủ công", "Manual proxy");
        put("Hướng dẫn", "Guide");
        put("Giới thiệu", "About");
        put("Đã cấp quyền Shizuku — các lần sau không cần cấp lại", "Shizuku permission granted — no need to grant again");
        put("Quyền Shizuku bị từ chối", "Shizuku permission denied");
        put("Mở menu", "Open menu");
        put("Chưa bật", "Off");
        put("Chia sẻ VPN", "VPN sharing");
        put("Chưa bật chia sẻ", "Sharing is off");
        put("Bật chia sẻ VPN", "Start VPN sharing");
        put("Gửi lên", "Upload");
        put("Nhận về", "Download");
        put("Kết nối", "Connection");
        put("Mở", "Open");
        put("Tự động bật khi mở ứng dụng", "Auto-start on launch");
        put("Tự bật chia sẻ VPN sau khi mở app", "Start VPN sharing when the app opens");
        put("Hãy khởi động Shizuku để tự động bật", "Start Shizuku to enable auto-start");
        put("Bật VPN và Hotspot trước, rồi nhấn “Bật chia sẻ VPN”. Quyền Shizuku chỉ cần cấp một lần.",
                "Turn on VPN and Hotspot first, then tap “Start VPN sharing”. Shizuku permission is only needed once.");
        put("Dùng khi thiết bị khách tự cấu hình proxy để đi qua VPN của điện thoại. Hỗ trợ HTTP, HTTPS CONNECT và SOCKS5.",
                "Use this when client devices configure a proxy manually to go through the phone's VPN. Supports HTTP, HTTPS CONNECT and SOCKS5.");
        put("Cài đặt", "Settings");
        put("Bật proxy thủ công", "Enable manual proxy");
        put("Chạy qua VPN bằng Shizuku", "Runs through the VPN via Shizuku");
        put("Địa chỉ IP", "IP address");
        put("Tự động", "Auto");
        put("Cổng", "Port");
        put("Áp dụng", "Apply");
        put("Địa chỉ kết nối", "Connection address");
        put("Đang tắt", "Off");
        put("Bật proxy để dùng địa chỉ này cho thiết bị khách.", "Turn on the proxy to use this address for client devices.");
        put("Trên thiết bị khách", "On client devices");
        put("Kết nối thiết bị khách vào hotspot hoặc cùng mạng Wi-Fi với điện thoại.",
                "Connect the client device to the hotspot or the same Wi-Fi as the phone.");
        put("Mở Wi-Fi → Sửa mạng → Proxy → Thủ công, nhập IP và cổng ở trên.",
                "Open Wi-Fi → Modify network → Proxy → Manual, then enter the IP and port above.");
        put("Với ứng dụng hỗ trợ SOCKS5, chọn SOCKS5 và nhập cùng địa chỉ IP:cổng.",
                "For apps that support SOCKS5, choose SOCKS5 and enter the same IP:port.");
        put("Proxy chạy dưới quyền Shizuku nên mọi kết nối đều đi qua VPN của điện thoại.",
                "The proxy runs under Shizuku, so all connections go through the phone's VPN.");
        put("Cách hoạt động", "How it works");
        put("Ứng dụng dùng Shizuku (không cần root) để tạo một TUN thử nghiệm và yêu cầu hệ thống ưu tiên mạng này cho hotspot. Khi hotspot khởi động lại, mọi thiết bị kết nối sẽ tự động đi qua VPN của điện thoại mà không cần cấu hình proxy trên thiết bị khách.",
                "The app uses Shizuku (no root) to create a test TUN and asks the system to prefer it for the hotspot. When the hotspot restarts, every connected device automatically goes through the phone's VPN without any proxy setup on the client.");
        put("Các bước sử dụng", "How to use");
        put("Cài và khởi động Shizuku (Gỡ lỗi không dây hoặc ADB).",
                "Install and start Shizuku (Wireless debugging or ADB).");
        put("Mở ứng dụng và cấp quyền Shizuku một lần duy nhất.",
                "Open the app and grant Shizuku permission once.");
        put("Bật VPN trên điện thoại rồi bật Hotspot.", "Turn on the VPN on the phone, then turn on Hotspot.");
        put("Nhấn “Bật chia sẻ VPN” ở Trang chủ — thiết bị khách tự động dùng VPN.",
                "Tap “Start VPN sharing” on Home — client devices automatically use the VPN.");
        put("Nhấn “Tắt chia sẻ” để trả hotspot về trạng thái bình thường.",
                "Tap “Stop sharing” to return the hotspot to normal.");
        put("Nếu không muốn tự động chuyển hotspot, mở mục Proxy thủ công: bật proxy, nhập IP và cổng (có thể để trống IP để tự động chọn IP hiện tại của điện thoại) rồi nhập IP:cổng vào cài đặt proxy của thiết bị khách. Hỗ trợ HTTP, HTTPS CONNECT và SOCKS5.",
                "If you don't want automatic hotspot routing, open Manual proxy: turn on the proxy, enter the IP and port (leave IP blank to use the phone's current IP automatically), then enter IP:port in the client's proxy settings. Supports HTTP, HTTPS CONNECT and SOCKS5.");
        put("Lưu ý", "Notes");
        put("Quyền Shizuku được lưu lại, không cần cấp lại mỗi lần mở app.",
                "Shizuku permission is saved and doesn't need to be granted again each time you open the app.");
        put("Sau khi khởi động lại máy, hãy mở Shizuku trước rồi mở ứng dụng.",
                "After restarting the phone, open Shizuku first, then open the app.");
        put("Bật VPN trước khi bật chia sẻ để thiết bị khách có mạng ngay.",
                "Turn on the VPN before sharing so client devices get internet right away.");
        put("Khi đang chia sẻ, điện thoại có thể mất mạng tạm thời vài giây do hotspot khởi động lại.",
                "While sharing, the phone may lose connectivity for a few seconds while the hotspot restarts.");
        put("Phiên bản ", "Version ");
        put("Chia sẻ VPN của điện thoại cho mọi thiết bị kết nối Hotspot — không cần root, không cần cấu hình proxy trên thiết bị khách.",
                "Share your phone's VPN with every device connected to the Hotspot — no root, no proxy setup on client devices.");
        put("Tính năng", "Features");
        put("Cấp quyền Shizuku một lần, dùng lại về sau", "Grant Shizuku permission once, reuse it later");
        put("Tự động định tuyến hotspot qua VPN", "Automatically route the hotspot through the VPN");
        put("Proxy thủ công HTTP / HTTPS CONNECT / SOCKS5", "Manual proxy: HTTP / HTTPS CONNECT / SOCKS5");
        put("Tự động bật khi mở ứng dụng", "Auto-start when the app opens");
        put("Giao diện 2 màu Navy & Mint, menu sidebar", "Two-colour Navy & Mint UI with sidebar menu");
        put("Cảm ơn bạn đã sử dụng ứng dụng.", "Thanks for using the app.");
        put("Quay lại trang chủ", "Back to Home");
        put("Shizuku đã sẵn sàng", "Shizuku is ready");
        put("Đã cấp quyền", "Permission granted");
        put("Đã cấp", "Granted");
        put("Chưa cấp quyền Shizuku", "Shizuku permission not granted");
        put("Chạm để cấp quyền một lần.", "Tap to grant permission once.");
        put("Cấp quyền", "Allow");
        put("Chưa kết nối Shizuku", "Shizuku not connected");
        put("Mở Shizuku để khởi động dịch vụ.", "Open Shizuku to start the service.");
        put("Quyền Shizuku đã được cấp và lưu lại.", "Shizuku permission is granted and saved.");
        put("Không tìm thấy ứng dụng Shizuku. Hãy cài Shizuku trước.", "Shizuku app not found. Please install Shizuku first.");
        put("Không mở được Shizuku: ", "Cannot open Shizuku: ");
        put("Shizuku chưa chạy. Hãy mở Shizuku và khởi động dịch vụ trước.",
                "Shizuku isn't running. Open Shizuku and start the service first.");
        put("Không xin được quyền: ", "Couldn't request permission: ");
        put("Shizuku chưa chạy. Hãy mở Shizuku trước.", "Shizuku isn't running. Open Shizuku first.");
        put("Cần cấp quyền Shizuku trước khi bật chia sẻ.", "Grant Shizuku permission before starting sharing.");
        put("Đang bật chia sẻ VPN qua hotspot...", "Starting VPN sharing over hotspot...");
        put("Không khởi động được dịch vụ: ", "Couldn't start the service: ");
        put("Đang tắt chia sẻ...", "Stopping sharing...");
        put("Không gửi được lệnh dừng: ", "Couldn't send stop command: ");
        put("Địa chỉ IP không hợp lệ (ví dụ 192.168.1.10)", "Invalid IP address (e.g. 192.168.1.10)");
        put("Cổng phải là số từ 1 đến 65535", "Port must be a number from 1 to 65535");
        put("Không bật được proxy", "Couldn't start the proxy");
        put("Không bật được proxy: ", "Couldn't start the proxy: ");
        put("Proxy đang chạy tại ", "Proxy running at ");
        put("Đã tắt proxy", "Proxy turned off");
        put("Đã lưu cổng %d (IP tự động)", "Saved port %d (automatic IP)");
        put("Đã lưu ", "Saved ");
        put("Đang bật", "Starting");
        put("Đang chia sẻ", "Sharing");
        put("Đang chia sẻ VPN qua hotspot", "Sharing VPN over hotspot");
        put("Proxy bật", "Proxy on");
        put("Đang chia sẻ VPN", "Sharing VPN");
        put("Thiết bị kết nối hotspot tự động dùng VPN.", "Connected devices automatically use the VPN.");
        put("Tắt chia sẻ", "Stop sharing");
        put("Đang bật...", "Starting...");
        put("Đang dừng...", "Stopping...");
        put("Đang thiết lập…", "Setting up…");
        put("Đang chuẩn bị TUN và khởi động lại hotspot.", "Preparing TUN and restarting the hotspot.");
        put("Đang bật…", "Starting…");
        put("Không thể bật chia sẻ", "Couldn't start sharing");
        put("Không bật được chia sẻ.", "Couldn't start sharing.");
        put("Thử lại", "Try again");
        put("Bật VPN và Hotspot trên điện thoại, sau đó nhấn nút bên dưới để thiết bị khách tự động dùng VPN.",
                "Turn on VPN and Hotspot on the phone, then tap the button below so client devices automatically use the VPN.");
        put("Để trống IP để tự động dùng %s.", "Leave IP blank to use %s automatically.");
        put("Đang chạy", "Running");
        put("Nhập địa chỉ này vào cài đặt proxy của thiết bị khách.", "Enter this address in the client device's proxy settings.");
        put("Đang áp dụng…", "Applying…");
        put("Lỗi: ", "Error: ");

        // Service / controller messages
        put("Chưa chạy", "Not running");
        put("Đang thiết lập TUN và chuyển hotspot...", "Setting up TUN and switching hotspot...");
        put("Đang chia sẻ VPN qua hotspot — thiết bị kết nối không cần cấu hình proxy",
                "Sharing VPN over hotspot — connected devices need no proxy setup");
        put("Đã dừng chia sẻ", "Sharing stopped");
        put("Đang kết nối Shizuku...", "Connecting to Shizuku...");
        put("Đang tạo TUN và chuyển hotspot...", "Creating TUN and switching hotspot...");
        put("Đang dừng...", "Stopping...");
        put("Đang dừng chia sẻ...", "Stopping sharing...");
        put("Dừng", "Stop");
        put("Trạng thái chia sẻ VPN qua hotspot", "VPN hotspot sharing status");
        put("Không có phản hồi từ Shizuku", "No response from Shizuku");
        put("Hết thời gian chờ Shizuku UserService", "Timed out waiting for Shizuku UserService");
        put("Shizuku trả về binder rỗng", "Shizuku returned an empty binder");
        put("Binder UserService không hợp lệ", "Invalid UserService binder");
        put("Cổng không hợp lệ (1-65535)", "Invalid port (1-65535)");

        // Battery optimisation
        put("Không giới hạn pin", "Unrestricted battery");
        put("Cho phép chạy nền", "Allow background running");
        put("Đã tắt tối ưu pin", "Battery optimization is off");
        put("Chạm để cấp quyền chạy nền", "Tap to allow background running");
        put("Đã bật", "Enabled");
        put("Cấp quyền không giới hạn pin", "Allow unrestricted battery");
        put("Để chia sẻ VPN ổn định khi tắt màn hình, hãy cấp quyền không giới hạn pin cho VPN Hotspot.",
                "To keep VPN sharing stable when the screen is off, allow unrestricted battery access for VPN Hotspot.");
        put("Để sau", "Later");
        put("Đã tắt tối ưu pin cho VPN Hotspot", "Battery optimization is already disabled for VPN Hotspot");
        put("Không mở được cài đặt pin", "Couldn't open battery settings");

        // Language
        put("Ngôn ngữ", "Language");
        put("Tiếng Việt", "Tiếng Việt");
        put("English", "English");

        // Updates
        put("Cập nhật", "Updates");
        put("Kiểm tra cập nhật", "Check for updates");
        put("Đang kiểm tra…", "Checking…");
        put("Đã là phiên bản mới nhất", "You're on the latest version");
        put("Có bản cập nhật mới", "Update available");
        put("Không kiểm tra được cập nhật", "Couldn't check for updates");
        put("Kiểm tra", "Check");
        put("Có bản mới v%s", "Version %s is available");
        put("Có bản cập nhật mới: v%s", "Update available: v%s");
        put("Tải về", "Download");
        put("Có gì mới", "What's new");
        put("Bạn đang dùng phiên bản %s.", "You're on version %s.");
        put("Không thể kiểm tra cập nhật. Hãy kiểm tra kết nối mạng.",
                "Couldn't check for updates. Check your network connection.");
        put("Không mở được liên kết: ", "Couldn't open link: ");
        put("Kiểm tra lại", "Check again");
        put("Đang kiểm tra bản cập nhật…", "Checking for updates…");
        put("Cập nhật ngay", "Update now");
        put("Cấp quyền cài ứng dụng", "Allow app installation");
        put("Để cài bản cập nhật, hãy cho phép VPN Hotspot cài đặt ứng dụng từ nguồn không xác định.",
                "To install the update, allow VPN Hotspot to install apps from unknown sources.");
        put("Mở cài đặt", "Open settings");
        put("Không mở được cài đặt quyền cài ứng dụng",
                "Couldn't open app installation permission settings");
        put("Đang tải bản cập nhật…", "Downloading update…");
        put("Đang tải… %d%%", "Downloading… %d%%");
        put("Tải bản cập nhật thất bại", "Failed to download the update");
        put("Không mở được trình cài đặt", "Couldn't open the installer");
        put("Đã cài đặt bản cập nhật", "Update installed");
        put("Cài đặt thất bại: ", "Installation failed: ");

        // Quick Settings tile
        put("VPN Hotspot", "VPN Hotspot");
        put("Cần quyền Shizuku để bật chia sẻ", "Shizuku permission is required to start sharing");
        put("Shizuku chưa chạy", "Shizuku isn't running");
        put("Mở ứng dụng để cấp quyền Shizuku", "Open the app to grant Shizuku permission");
    }
}
