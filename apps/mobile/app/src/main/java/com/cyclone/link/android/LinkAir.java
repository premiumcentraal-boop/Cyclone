package com.cyclone.link.android;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** How a PC finds this phone on the local network. It proves nothing: the keys do. Use it from the main thread. */
public final class LinkAir {
    private final Context context;
    private final String name;
    private final String type;
    private final Handler main = new Handler(Looper.getMainLooper());
    private NsdManager.RegistrationListener announced;

    /** {@code name} is what others on the network can read, so give no person's or phone's name; {@code type} is like {@code _cyclone-link._tcp}. */
    public LinkAir(Context context, String name, String type) {
        this.context = context.getApplicationContext();
        this.name = name;
        this.type = type;
    }

    /** This phone's own addresses on the local network, Wi-Fi first. */
    public static List<String> addresses() {
        List<String> wifi = new ArrayList<>();
        List<String> other = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) continue;
                List<String> into = nic.getName().startsWith("wlan") ? wifi : other;
                for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                    String text = address.getHostAddress();
                    if (address instanceof Inet4Address && address.isSiteLocalAddress() && text != null && !wifi.contains(text) && !other.contains(text)) into.add(text);
                }
            }
        } catch (SocketException | RuntimeException e) {
            return Collections.emptyList();
        }
        wifi.addAll(other);
        return new ArrayList<>(wifi.subList(0, Math.min(4, wifi.size())));
    }

    public boolean announced() {
        return announced != null;
    }

    public void announce(int port) {
        silence();
        NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
            @Override public void onServiceRegistered(NsdServiceInfo info) {}
            @Override public void onServiceUnregistered(NsdServiceInfo info) {}
            @Override public void onUnregistrationFailed(NsdServiceInfo info, int code) {}

            @Override
            public void onRegistrationFailed(NsdServiceInfo info, int code) {
                NsdManager.RegistrationListener failed = this;
                main.post(() -> {
                    if (announced == failed) announced = null;
                });
            }
        };
        announced = listener;
        try {
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(name);
            info.setServiceType(type);
            info.setPort(port);
            context.getSystemService(NsdManager.class).registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (RuntimeException e) {
            announced = null;
        }
    }

    public void silence() {
        NsdManager.RegistrationListener listener = announced;
        announced = null;
        if (listener == null) return;
        try {
            context.getSystemService(NsdManager.class).unregisterService(listener);
        } catch (RuntimeException e) {
            // It was not registered any more.
        }
    }
}
