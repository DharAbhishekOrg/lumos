/*
 * Lumos - android-app/app / Network service discovery on Wi-Fi: the phone's LanDiscovery.Directory.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, SRS-TRN-003
 * ADRs: ADR-018
 * Threading: any-thread for the calls; NSD reports on its own thread and
 * LanDiscovery hands every sighting to the links executor
 * Notes: WP-06 S9b. Android's NsdManager, no library. The advert is
 * LAN_SERVICE_TYPE under the random instance name on the link server's port,
 * with no attributes (no TXT record). Browsing resolves each phone found
 * whose name is shaped like ours (others are not even resolved): on API 34
 * and later through registerServiceInfoCallback, before that through
 * resolveService, which API 34 deprecated. No permission beyond INTERNET is
 * needed at the current target SDK (36).
 */

package com.lumos.app.lan;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import androidx.annotation.RequiresApi;
import com.lumos.protocol.LumosConstants;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.Executor;

/** NSD advertise and browse for Lumos phones on the same Wi-Fi. */
public final class NsdDirectory implements LanDiscovery.Directory {

    private final NsdManager nsd;
    private final Executor callbacks;
    private NsdManager.RegistrationListener registration;
    private NsdManager.DiscoveryListener discovery;

    /**
     * @param nsd the system's NsdManager
     * @param callbacks where API 34+ resolution callbacks run
     */
    public NsdDirectory(final NsdManager nsd, final Executor callbacks) {
        this.nsd = nsd;
        this.callbacks = callbacks;
    }

    @Override
    public synchronized void advertise(final String instanceName, final int port) {
        stopAdvertising();
        final NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName(instanceName);
        info.setServiceType(LumosConstants.LAN_SERVICE_TYPE_VALUE);
        info.setPort(port);
        final NsdManager.RegistrationListener listener = new Quiet.Registration();
        registration = listener;
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
    }

    @Override
    public synchronized void stopAdvertising() {
        final NsdManager.RegistrationListener listener = registration;
        registration = null;
        if (listener != null) {
            try {
                nsd.unregisterService(listener);
            } catch (final IllegalArgumentException notRegistered) {
                // Registration had already failed; nothing is advertised.
            }
        }
    }

    @Override
    public synchronized void browse(final LanDiscovery.Browser browser) {
        stopBrowsing();
        final NsdManager.DiscoveryListener listener = new Quiet.Discovery() {
            @Override
            public void onServiceFound(final NsdServiceInfo info) {
                if (LanInstanceName.isWellFormed(info.getServiceName())) {
                    resolve(info, browser);
                }
            }

            @Override
            public void onServiceLost(final NsdServiceInfo info) {
                browser.lost(info.getServiceName());
            }
        };
        discovery = listener;
        nsd.discoverServices(LumosConstants.LAN_SERVICE_TYPE_VALUE, NsdManager.PROTOCOL_DNS_SD, listener);
    }

    @Override
    public synchronized void stopBrowsing() {
        final NsdManager.DiscoveryListener listener = discovery;
        discovery = null;
        if (listener != null) {
            try {
                nsd.stopServiceDiscovery(listener);
            } catch (final IllegalArgumentException notDiscovering) {
                // Discovery had already failed to start.
            }
        }
    }

    private void resolve(final NsdServiceInfo info, final LanDiscovery.Browser browser) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveCurrent(info, browser);
        } else {
            resolveLegacy(info, browser);
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private void resolveCurrent(final NsdServiceInfo info, final LanDiscovery.Browser browser) {
        final NsdManager.ServiceInfoCallback callback = new NsdManager.ServiceInfoCallback() {
            @Override
            public void onServiceInfoCallbackRegistrationFailed(final int errorCode) {
                // Not resolved; the phone is simply not listed.
            }

            @Override
            public void onServiceUpdated(final NsdServiceInfo resolved) {
                final List<InetAddress> hosts = resolved.getHostAddresses();
                if (!hosts.isEmpty()) {
                    browser.found(resolved.getServiceName(), hosts.get(0).getHostAddress(), resolved.getPort());
                }
                try {
                    nsd.unregisterServiceInfoCallback(this);
                } catch (final IllegalArgumentException alreadyGone) {
                    // Already unregistered.
                }
            }

            @Override
            public void onServiceLost() {
                browser.lost(info.getServiceName());
            }

            @Override
            public void onServiceInfoCallbackUnregistered() {
                // Nothing to release.
            }
        };
        nsd.registerServiceInfoCallback(info, callbacks, callback);
    }

    // resolveService is deprecated from API 34; it is the only resolver before it.
    @SuppressWarnings("deprecation")
    private void resolveLegacy(final NsdServiceInfo info, final LanDiscovery.Browser browser) {
        nsd.resolveService(info, new LegacyResolve(browser));
    }

    /** Before API 34: one resolution, reported to the browser. */
    private static final class LegacyResolve implements NsdManager.ResolveListener {
        private final LanDiscovery.Browser browser;

        LegacyResolve(final LanDiscovery.Browser browser) {
            this.browser = browser;
        }

        @Override
        public void onResolveFailed(final NsdServiceInfo failed, final int errorCode) {
            // Not resolved; the phone is simply not listed.
        }

        @Override
        public void onServiceResolved(final NsdServiceInfo resolved) {
            final InetAddress host = resolved.getHost();
            if (host != null) {
                browser.found(resolved.getServiceName(), host.getHostAddress(), resolved.getPort());
            }
        }
    }

    /** Listeners whose only job is to be accepted; failures leave Bluetooth working alone. */
    private static final class Quiet {

        private Quiet() {}

        static class Registration implements NsdManager.RegistrationListener {
            @Override
            public void onRegistrationFailed(final NsdServiceInfo info, final int errorCode) {
                // Not advertised; other phones still find this one over Bluetooth.
            }

            @Override
            public void onUnregistrationFailed(final NsdServiceInfo info, final int errorCode) {
                // The advert ends with the process at the latest.
            }

            @Override
            public void onServiceRegistered(final NsdServiceInfo info) {
                // Advertised.
            }

            @Override
            public void onServiceUnregistered(final NsdServiceInfo info) {
                // Withdrawn.
            }
        }

        abstract static class Discovery implements NsdManager.DiscoveryListener {
            @Override
            public void onStartDiscoveryFailed(final String serviceType, final int errorCode) {
                // Not browsing; Bluetooth carries on alone.
            }

            @Override
            public void onStopDiscoveryFailed(final String serviceType, final int errorCode) {
                // Ends with the process at the latest.
            }

            @Override
            public void onDiscoveryStarted(final String serviceType) {
                // Browsing.
            }

            @Override
            public void onDiscoveryStopped(final String serviceType) {
                // Stopped.
            }
        }
    }
}
