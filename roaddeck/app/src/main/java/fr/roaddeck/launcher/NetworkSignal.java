package fr.roaddeck.launcher;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

/** A local measurement of the default transport. No radio scan, probe, or network identifier. */
final class NetworkSignal {
    static final int UNKNOWN = -1;
    final String type, label;
    final int level; // 0..100 of the displayed scale, -1 if not measured
    final boolean validated;

    private NetworkSignal(String type, String label, int level, boolean validated) {
        this.type = type;
        this.label = label;
        this.level = level;
        this.validated = validated;
    }

    static NetworkSignal unavailable() {
        return new NetworkSignal("unknown", "Signal indisponible", UNKNOWN, false);
    }

    static NetworkSignal offline() {
        return new NetworkSignal("offline", "Hors ligne", UNKNOWN, false);
    }

    private static String suffix(boolean validated) {
        return validated ? "" : "   ·   Internet non confirmé";
    }

    @SuppressWarnings("deprecation") // API 26+ static conversion needs no Wi-Fi manager access.
    static NetworkSignal wifi(int rssi, boolean validated) {
        // -127 is WifiInfo's invalid RSSI. Some vendor builds return zero or
        // NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED while roaming.
        boolean measured = rssi > -127 && rssi < 0;
        String text = measured ? "−" + (-rssi) + " dBm" : "Niveau indisponible";
        int level = measured ? WifiManager.calculateSignalLevel(rssi, 101) : UNKNOWN;
        return new NetworkSignal("wifi", "Wi-Fi   ·   " + text + suffix(validated), level, validated);
    }

    static NetworkSignal mobile(int bars, boolean validated) {
        boolean measured = bars >= 0 && bars <= 4;
        String text = measured ? bars + "/4" : "Niveau indisponible";
        return new NetworkSignal("mobile", "Mobile   ·   " + text + suffix(validated),
                measured ? bars * 25 : UNKNOWN, validated);
    }

    static NetworkSignal read(Context app) {
        try {
            ConnectivityManager manager = app.getSystemService(ConnectivityManager.class);
            if (manager == null) return unavailable();
            Network network = manager.getActiveNetwork();
            if (network == null) return offline();
            NetworkCapabilities c = manager.getNetworkCapabilities(network);
            if (c == null) return unavailable();
            boolean valid = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                return new NetworkSignal("vpn", "VPN" + suffix(valid), UNKNOWN, valid);
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
                return new NetworkSignal("ethernet", "Ethernet" + suffix(valid), UNKNOWN, valid);
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                int rssi = Integer.MIN_VALUE;
                if (Build.VERSION.SDK_INT >= 29) {
                    rssi = c.getSignalStrength();
                    if (c.getTransportInfo() instanceof WifiInfo) {
                        int current = ((WifiInfo) c.getTransportInfo()).getRssi();
                        if (current > -127 && current < 0) rssi = current;
                    }
                }
                return wifi(rssi, valid);
            }
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
                return mobile(mobileBars(app), valid);
            return new NetworkSignal("other", "Réseau   ·   Niveau indisponible" + suffix(valid), UNKNOWN, valid);
        } catch (RuntimeException unavailable) {
            return unavailable();
        }
    }

    private static int mobileBars(Context app) {
        if (Build.VERSION.SDK_INT < 28) return UNKNOWN;
        try {
            int dataSim = SubscriptionManager.getDefaultDataSubscriptionId();
            if (dataSim == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return UNKNOWN;
            TelephonyManager phones = app.getSystemService(TelephonyManager.class);
            if (phones == null) return UNKNOWN;
            SignalStrength signal = phones.createForSubscriptionId(dataSim).getSignalStrength();
            if (signal == null) return UNKNOWN;
            // A default/empty SignalStrength can report zero without a measurement.
            if (Build.VERSION.SDK_INT >= 29 && signal.getCellSignalStrengths().isEmpty()) return UNKNOWN;
            return signal.getLevel();
        } catch (RuntimeException unsupported) {
            return UNKNOWN;
        }
    }
}
