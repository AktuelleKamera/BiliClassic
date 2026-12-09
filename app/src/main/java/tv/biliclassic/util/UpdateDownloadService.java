package tv.biliclassic.util;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.IBinder;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Arrays;

import tv.biliclassic.R;

/** Downloads one update in the background; installation always requires a user action. */
public final class UpdateDownloadService extends Service {
    private static final int PROGRESS_ID = 7201;
    private static final int RESULT_ID = 7202;
    private static final String CHANNEL = "update_download";
    private static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final int TIMEOUT = 15000;
    private boolean running;
    private volatile boolean destroyed;

    public static void start(final Context context, final UpdatePackage update) {
        if (update == null) {
            Toast.makeText(context, R.string.invalid_download_url, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(context, UpdateDownloadService.class);
        intent.putExtra("url", update.url);
        intent.putExtra("sha256", update.sha256);
        intent.putExtra("size", update.size);
        intent.putExtra("version", update.version);
        try {
            if (SdkHelper.getSdkInt() >= 26) {
                Context.class.getMethod("startForegroundService", Intent.class)
                        .invoke(context, intent);
            } else {
                context.startService(intent);
            }
            Toast.makeText(context, R.string.update_download_started, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(context, R.string.update_download_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    // API 1–4 dispatch through onStart, newer versions dispatch through onStartCommand.
    @Override public void onStart(Intent intent, int startId) { begin(intent); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        begin(intent);
        return START_NOT_STICKY;
    }

    private void begin(Intent intent) {
        if (running) return;
        try {
            if (SdkHelper.getSdkInt() >= 26) Channels.create(this);
            Notification progress = notification(R.string.update_download_started, null, 0, 0);
            if (SdkHelper.getSdkInt() >= 5) {
                Service.class.getMethod("startForeground", int.class, Notification.class)
                        .invoke(this, PROGRESS_ID, progress);
            } else {
                notify(PROGRESS_ID, progress);
            }
        } catch (Exception e) {
            stopSelf();
            return;
        }
        if (intent == null || !UpdatePackage.isHttpUrl(intent.getStringExtra("url"))) {
            stopSelf();
            return;
        }
        running = true;
        final UpdatePackage update = new UpdatePackage(intent.getStringExtra("url"),
                intent.getStringExtra("sha256"), intent.getLongExtra("size", 0),
                intent.getIntExtra("version", 0));
        new Thread(new Runnable() {
            @Override public void run() { download(update); }
        }, "UpdateDownload").start();
    }

    static File directory(Context context) {
        return new File(context.getFilesDir(), "updates");
    }

    private void download(UpdatePackage update) {
        File part = null;
        try {
            if (update.size > MAX_BYTES) throw new IOException("APK too large");
            File dir = directory(this);
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No update directory");
            part = File.createTempFile("update-", ".part", dir);
            URL url = new URL(update.url);
            boolean complete = false;
            if ("https".equals(url.getProtocol())
                    && WolfTls.isSupportedEnvironment() && WolfTls.tryLoad()) {
                try {
                    transfer(url, update, part, true);
                    verifyApk(part, update.version);
                    complete = true;
                } catch (IOException e) {
                    android.util.Log.w("UpdateDownload", "WolfSSL download failed; trying system TLS");
                } catch (LinkageError e) {
                    android.util.Log.w("UpdateDownload", "WolfSSL unavailable; trying system TLS");
                }
            }
            if (!complete) {
                transfer(url, update, part, false);
                verifyApk(part, update.version);
            }
            if (destroyed) return;
            File apk = new File(dir, part.getName().replace(".part", ".apk"));
            if (!part.renameTo(apk)) throw new IOException("Cannot finalize APK");
            Intent install = new Intent(this, UpdateInstallActivity.class);
            install.putExtra("file", apk.getName());
            install.putExtra("version", update.version);
            PendingIntent action = PendingIntent.getActivity(this, RESULT_ID, install,
                    PendingIntent.FLAG_UPDATE_CURRENT | (SdkHelper.getSdkInt() >= 23 ? 0x04000000 : 0));
            notify(RESULT_ID, notification(R.string.update_download_ready, action, -1, -1));
            File[] oldFiles = dir.listFiles();
            if (oldFiles != null) {
                for (File old : oldFiles) {
                    if (!old.equals(apk) && old.getName().matches("update-[0-9]+\\.(apk|part)")) old.delete();
                }
            }
        } catch (Exception e) {
            android.util.Log.w("UpdateDownload", "Update download/verification failed", e);
            if (!destroyed) notify(RESULT_ID, notification(R.string.update_download_failed, null, -1, -1));
        } finally {
            if (part != null) part.delete();
            stopSelf();
        }
    }

    private void transfer(URL url, UpdatePackage update, File part, boolean wolf) throws Exception {
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (destroyed) throw new IOException("Download stopped");
            WolfTlsConnection tls = null;
            HttpURLConnection system = null;
            InputStream in = null;
            try {
                boolean https = "https".equals(url.getProtocol());
                if (wolf && https) {
                    tls = new WolfTlsConnection(url.toExternalForm(), null);
                    tls.setConnectTimeout(TIMEOUT);
                } else {
                    // Use the platform trust store and hostname checks for HTTPS.
                    system = (HttpURLConnection) url.openConnection();
                    system.setInstanceFollowRedirects(false);
                    system.setConnectTimeout(TIMEOUT);
                    system.setReadTimeout(TIMEOUT);
                    system.setRequestProperty("Accept-Encoding", "identity");
                    system.setRequestProperty("Connection", "close");
                }
                int status = tls != null ? tls.getResponseCode() : system.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = tls != null ? tls.getHeader("Location") : system.getHeaderField("Location");
                    if (location == null) throw new IOException("Missing redirect location");
                    URL next = new URL(url, location);
                    if (!UpdatePackage.isHttpUrl(next.toExternalForm())
                            || (https && !"https".equals(next.getProtocol()))) {
                        throw new IOException("Unsupported update redirect");
                    }
                    url = next;
                    continue;
                }
                if (status != 200) throw new IOException("HTTP " + status);
                long length;
                if (tls != null) {
                    in = tls.getInputStream();
                    length = tls.getContentLength();
                    String encoding = tls.getHeader("Transfer-Encoding");
                    if (encoding != null && !"identity".equalsIgnoreCase(encoding)) {
                        if (!"chunked".equalsIgnoreCase(encoding)) throw new IOException("Unsupported transfer encoding");
                        in = new UpdateChunkedInputStream(in);
                        length = -1;
                    }
                } else {
                    length = system.getContentLength();
                    in = system.getInputStream();
                }
                store(in, part, update, length);
                return;
            } finally {
                if (in != null) try { in.close(); } catch (IOException ignored) {}
                if (system != null) system.disconnect();
                if (tls != null) tls.disconnect();
            }
        }
        throw new IOException("Too many update redirects");
    }

    private void store(InputStream in, File part, UpdatePackage update, long length) throws Exception {
        if (length > MAX_BYTES || (length >= 0 && update.size > 0 && length != update.size)) {
            throw new IOException("Unexpected APK size");
        }
        long expected = update.size > 0 ? update.size : length;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        FileOutputStream out = new FileOutputStream(part);
        long total = 0;
        long lastNotify = 0;
        try {
            byte[] buffer = new byte[16384];
            int count;
            while (!destroyed && (count = in.read(buffer)) != -1) {
                total += count;
                if (total > MAX_BYTES || (expected >= 0 && total > expected)) throw new IOException("APK too large");
                out.write(buffer, 0, count);
                digest.update(buffer, 0, count);
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastNotify > 700) {
                    lastNotify = now;
                    notify(PROGRESS_ID, notification(R.string.update_download_started, null,
                            expected > 0 ? 100 : 0, expected > 0 ? (int) (total * 100 / expected) : 0));
                }
            }
        } finally {
            out.close();
        }
        if (destroyed || total == 0 || (expected >= 0 && total != expected)) throw new IOException("Incomplete APK");
        if (update.sha256 != null && update.sha256.length() > 0) {
            StringBuilder actual = new StringBuilder();
            for (byte b : digest.digest()) {
                actual.append(Character.forDigit((b >>> 4) & 15, 16));
                actual.append(Character.forDigit(b & 15, 16));
            }
            if (!update.sha256.equalsIgnoreCase(actual.toString())) throw new IOException("APK checksum mismatch");
        }
    }

    static void verifyApk(Context context, File file, int version) throws IOException {
        PackageManager pm = context.getPackageManager();
        try {
            PackageInfo installed = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            PackageInfo archive = pm.getPackageArchiveInfo(file.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            if (archive == null || !context.getPackageName().equals(archive.packageName)
                    || archive.versionCode <= installed.versionCode
                    || (version > 0 && archive.versionCode != version)
                    || installed.signatures == null || installed.signatures.length == 0
                    || archive.signatures == null
                    || !new HashSet<Signature>(Arrays.asList(installed.signatures))
                            .equals(new HashSet<Signature>(Arrays.asList(archive.signatures)))) {
                throw new IOException("Unexpected APK package, version or signer");
            }
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException("Cannot identify installed package");
        }
    }

    private void verifyApk(File file, int version) throws IOException { verifyApk(this, file, version); }

    /** Decodes HTTP/1.1 chunked bodies used by some WolfSSL HTTPS servers. */
    private static final class UpdateChunkedInputStream extends InputStream {
        private final InputStream in;
        private long remaining;
        private boolean needChunk = true;
        private boolean needCrlf;
        private boolean finished;

        UpdateChunkedInputStream(InputStream in) { this.in = in; }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            return count < 0 ? -1 : one[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (finished) return -1;
            if (needChunk) {
                if (needCrlf) {
                    consumeCrlf();
                    needCrlf = false;
                }
                String line = readLine();
                int extension = line.indexOf(';');
                if (extension >= 0) line = line.substring(0, extension);
                try { remaining = Long.parseLong(line.trim(), 16); }
                catch (NumberFormatException e) { throw new IOException("Invalid chunk size"); }
                if (remaining < 0) throw new IOException("Invalid chunk size");
                if (remaining == 0) {
                    while (readLine().length() > 0) { }
                    finished = true;
                    return -1;
                }
                needChunk = false;
            }
            int wanted = (int) Math.min((long) len, remaining);
            int count = in.read(b, off, wanted);
            if (count < 0) throw new IOException("Truncated chunk");
            remaining -= count;
            if (remaining == 0) {
                needChunk = true;
                needCrlf = true;
            }
            return count;
        }

        private String readLine() throws IOException {
            StringBuilder line = new StringBuilder();
            int value;
            while ((value = in.read()) != -1) {
                if (value == '\n') return line.toString();
                if (value != '\r') line.append((char) value);
                if (line.length() > 1024) throw new IOException("Chunk line too long");
            }
            throw new IOException("Truncated chunk header");
        }

        private void consumeCrlf() throws IOException {
            int first = in.read();
            if (first == '\r') {
                if (in.read() != '\n') throw new IOException("Invalid chunk terminator");
            } else if (first != '\n') {
                throw new IOException("Invalid chunk terminator");
            }
        }

        @Override public void close() throws IOException { in.close(); }
    }

    private void notify(int id, Notification notification) {
        try {
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(id, notification);
        } catch (RuntimeException ignored) {}
    }

    private Notification notification(int title, PendingIntent action, int max, int progress) {
        int icon = max >= 0 ? android.R.drawable.stat_sys_download : android.R.drawable.stat_sys_download_done;
        if (SdkHelper.getSdkInt() >= 26) return Channels.notification(this, title, icon, action, max, progress);
        if (SdkHelper.getSdkInt() >= 14) return Modern.notification(this, title, icon, action, max, progress);
        Notification n = new Notification(icon, getString(title), System.currentTimeMillis());
        n.flags = max >= 0 ? Notification.FLAG_ONGOING_EVENT : Notification.FLAG_AUTO_CANCEL;
        try {
            Notification.class.getMethod("setLatestEventInfo", Context.class, CharSequence.class,
                            CharSequence.class, PendingIntent.class)
                    .invoke(n, this, getString(title), max > 0
                            ? getString(R.string.update_download_progress, progress)
                            : getString(R.string.app_name), action);
        } catch (Exception ignored) {}
        return n;
    }

    private static String notificationText(Context c, int max, int progress) {
        return max > 0 ? c.getString(R.string.update_download_progress, progress) : null;
    }

    private static class Modern {
        static Notification notification(Context c, int title, int icon, PendingIntent action, int max, int progress) {
            Notification.Builder b = new Notification.Builder(c).setSmallIcon(icon).setContentTitle(c.getString(title));
            String text = notificationText(c, max, progress);
            if (text != null) b.setContentText(text);
            configure(b, action, max, progress);
            return b.getNotification();
        }
        static void configure(Notification.Builder b, PendingIntent action, int max, int progress) {
            if (max >= 0) b.setOngoing(true).setProgress(max, progress, max == 0);
            else b.setAutoCancel(true).setContentIntent(action);
        }
    }

    private static class Channels {
        static void create(Context c) {
            ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(
                    new android.app.NotificationChannel(CHANNEL, c.getString(R.string.update_download_channel),
                            NotificationManager.IMPORTANCE_LOW));
        }
        static Notification notification(Context c, int title, int icon, PendingIntent action, int max, int progress) {
            Notification.Builder b = new Notification.Builder(c, CHANNEL).setSmallIcon(icon).setContentTitle(c.getString(title));
            String text = notificationText(c, max, progress);
            if (text != null) b.setContentText(text);
            Modern.configure(b, action, max, progress);
            return b.build();
        }
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (SdkHelper.getSdkInt() >= 5) {
            try { Service.class.getMethod("stopForeground", boolean.class).invoke(this, true); }
            catch (Exception ignored) {}
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.cancel(PROGRESS_ID);
        super.onDestroy();
    }
}
