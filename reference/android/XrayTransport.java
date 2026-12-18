package org.telegram.utils.proxy;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.tgnet.RequestTimeDelegate;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.SecureRandom;

import libv2ray.CoreCallbackHandler;
import libv2ray.CoreController;
import libv2ray.Libv2ray;

/**
 * Runs Xray-core inside the app process with a SOCKS5 inbound on 127.0.0.1.
 * Telegram's own network layer is then pointed at that local SOCKS5 port,
 * so only Telegram traffic goes through the VPN key (no system VPN needed).
 */
public final class XrayTransport {

    private static final long CHECK_TIMEOUT = 25_000;

    public static final class Endpoint {
        public final int port;
        public final String user;
        public final String pass;

        Endpoint(int port, String user, String pass) {
            this.port = port;
            this.user = user;
            this.pass = pass;
        }
    }

    public interface Tester {
        void check(String host, int port, String user, String pass, RequestTimeDelegate delegate);
    }

    private static final Object lock = new Object();
    private static boolean envReady;
    private static CoreController controller;
    private static String runningLink;
    private static Endpoint endpoint;

    private XrayTransport() {
    }

    /** Starts (or reuses) Xray for the given key. Returns null if the key is broken or Xray failed. */
    public static Endpoint start(String link) {
        synchronized (lock) {
            if (controller != null && link.equals(runningLink) && controller.getIsRunning()) {
                return endpoint;
            }
            stopLocked();
            Instance instance = launch(link);
            if (instance == null) {
                return null;
            }
            controller = instance.controller;
            endpoint = instance.endpoint;
            runningLink = link;
            return endpoint;
        }
    }

    public static void stop() {
        synchronized (lock) {
            stopLocked();
        }
    }

    public static boolean isRunning() {
        synchronized (lock) {
            return controller != null && controller.getIsRunning();
        }
    }

    /** Measures the ping of a key: through the running core, or through a short-lived one. */
    public static void checkProxy(ProxySettings settings, RequestTimeDelegate delegate, Tester tester) {
        if (settings == null || settings.getType() != ProxySettings.Type.XRAY || !settings.isValid()) {
            if (delegate != null) {
                delegate.run(-1);
            }
            return;
        }
        final String link = settings.getAddress();
        Endpoint running = null;
        synchronized (lock) {
            if (controller != null && link.equals(runningLink) && controller.getIsRunning()) {
                running = endpoint;
            }
        }
        if (running != null) {
            tester.check("127.0.0.1", running.port, running.user, running.pass, delegate);
            return;
        }

        new Thread(() -> {
            final Instance temp = launch(link);
            if (temp == null) {
                AndroidUtilities.runOnUIThread(() -> delegate.run(-1));
                return;
            }
            final boolean[] finished = new boolean[1];
            final Runnable timeout = () -> {
                if (markFinished(finished)) {
                    stopInstance(temp.controller);
                    delegate.run(-1);
                }
            };
            AndroidUtilities.runOnUIThread(() -> {
                AndroidUtilities.runOnUIThread(timeout, CHECK_TIMEOUT);
                tester.check("127.0.0.1", temp.endpoint.port, temp.endpoint.user, temp.endpoint.pass, time -> {
                    if (markFinished(finished)) {
                        AndroidUtilities.cancelRunOnUIThread(timeout);
                        new Thread(() -> stopInstance(temp.controller), "xray-check-stop").start();
                        delegate.run(time);
                    }
                });
            });
        }, "xray-check").start();
    }

    private static boolean markFinished(boolean[] finished) {
        synchronized (finished) {
            if (finished[0]) {
                return false;
            }
            finished[0] = true;
            return true;
        }
    }

    // ------------------------------------------------------------------

    private static final class Instance {
        final CoreController controller;
        final Endpoint endpoint;

        Instance(CoreController controller, Endpoint endpoint) {
            this.controller = controller;
            this.endpoint = endpoint;
        }
    }

    private static Instance launch(String link) {
        try {
            XrayLinks.Parsed parsed = XrayLinks.parse(link);
            ensureEnv();
            int port = freePort();
            String user = randomToken();
            String pass = randomToken();
            String config = XrayLinks.buildConfig(parsed, port, user, pass);
            CoreController c = Libv2ray.newCoreController(new Callback());
            c.startLoop(config, 0);
            if (!c.getIsRunning()) {
                return null;
            }
            return new Instance(c, new Endpoint(port, user, pass));
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    private static void stopLocked() {
        if (controller != null) {
            stopInstance(controller);
        }
        controller = null;
        runningLink = null;
        endpoint = null;
    }

    private static void stopInstance(CoreController c) {
        try {
            c.stopLoop();
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void ensureEnv() {
        if (envReady) {
            return;
        }
        String path = "";
        try {
            if (ApplicationLoader.applicationContext != null) {
                path = ApplicationLoader.applicationContext.getFilesDir().getAbsolutePath();
            }
        } catch (Throwable ignore) {
        }
        Libv2ray.initCoreEnv(path, "");
        envReady = true;
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    private static String randomToken() {
        byte[] b = new byte[12];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    private static final class Callback implements CoreCallbackHandler {
        @Override
        public long startup() {
            return 0;
        }

        @Override
        public long shutdown() {
            return 0;
        }

        @Override
        public long onEmitStatus(long code, String message) {
            FileLog.d("xray: " + message);
            return 0;
        }
    }
}
