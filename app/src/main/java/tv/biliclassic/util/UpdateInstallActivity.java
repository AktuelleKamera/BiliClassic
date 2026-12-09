package tv.biliclassic.util;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;

import tv.biliclassic.R;

/** Opens the verified APK in Android's package installer after explicit user action. */
public final class UpdateInstallActivity extends Activity {
    private File apk;
    private int version;
    private boolean waitingForPermission;
    private boolean launchedInstaller;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String name = getIntent().getStringExtra("file");
        version = getIntent().getIntExtra("version", 0);
        File dir = UpdateDownloadService.directory(this);
        if (name == null || name.length() == 0 || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            fail();
            return;
        }
        apk = new File(dir, name);
        try {
            if (!apk.isFile()) throw new java.io.IOException("APK missing");
            UpdateDownloadService.verifyApk(this, apk, version);
        } catch (Exception e) {
            fail();
            return;
        }
        requestPermissionOrInstall();
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForPermission) {
            waitingForPermission = false;
            if (canInstallUnknownApps()) launchInstaller();
            else fail();
        }
    }

    private boolean canInstallUnknownApps() {
        if (SdkHelper.getSdkInt() < 26) return true;
        try {
            Object value = PackageManager.class.getMethod("canRequestPackageInstalls")
                    .invoke(getPackageManager());
            return Boolean.TRUE.equals(value);
        } catch (Throwable t) {
            return false;
        }
    }

    private void requestPermissionOrInstall() {
        if (SdkHelper.getSdkInt() >= 26 && !canInstallUnknownApps()) {
            try {
                waitingForPermission = true;
                Intent settings = new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES");
                settings.setData(Uri.parse("package:" + getPackageName()));
                startActivity(settings);
                return;
            } catch (Exception e) {
                waitingForPermission = false;
                fail();
                return;
            }
        }
        launchInstaller();
    }

    private void launchInstaller() {
        if (launchedInstaller || apk == null) return;
        try {
            launchedInstaller = true;
            Uri uri = FileProviderCompat.getUriForFile(this, apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
            finish();
        } catch (Exception e) {
            fail();
        }
    }

    private void fail() {
        Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_LONG).show();
        finish();
    }
}
