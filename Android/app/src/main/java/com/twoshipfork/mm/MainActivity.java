package com.twoshipfork.mm;
import org.libsdl.app.SDLActivity;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.zip.ZipFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import android.Manifest;
import android.content.pm.PackageManager;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import android.os.Build;
import android.view.Surface;
import android.hardware.SensorManager;
import android.hardware.SensorEventListener;
import android.hardware.SensorEvent;
import android.hardware.Sensor;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.io.ByteArrayOutputStream;
import org.json.JSONObject;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import android.util.Log;

import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.graphics.drawable.GradientDrawable;

//This class is the main SDLActivity and just sets up a bunch of default files and the input overlay
public class MainActivity extends SDLActivity{

    SharedPreferences preferences;
    private static final CountDownLatch setupLatch = new CountDownLatch(1);
    private static String currentDataRootPath = "/storage/emulated/0/2S2H";
    private static final String PREF_DATA_ROOT_PATH = "dataRootPath";
    private static final String PREF_LEGACY_DATA_MIGRATION_COMPLETE = "legacyDataMigrationComplete";
    private static final String PREF_TOUCH_CONTROLS_DISABLED = "touchControlsDisabled";
    // Legacy key name: true means the touch controls are hidden, not visible.
    private static final String PREF_TOUCH_CONTROLS_HIDDEN = "controlsVisible";
    private static final String PREF_TOUCH_FACE_BUTTON_LAYOUT = "touchFaceButtonLayout";
    private static final String PREF_TOUCH_LEFT_STICK_FLOATING = "touchLeftStickFloating";
    private static final int TOUCH_FACE_BUTTON_LAYOUT_ABXY = 0;
    private static final int TOUCH_FACE_BUTTON_LAYOUT_BAYX = 1;
    private static final int TOUCH_FACE_BUTTON_LAYOUT_GAMECUBE = 2;
    private static final String SUPPORT_FILES_VERSION_MARKER = ".android_support_files_version";
    private static final String SAFE_MODE_MARKER = ".android_safe_mode";
    private static final String SUPPORT_ARCHIVE = "2ship.o2r";
    private static final String DEFAULT_SHADER = "shaders/opengl/default.shader.glsl";
    private AlertDialog dataRootMigrationDialog;
    private AlertDialog setupProgressDialog;
    private boolean supportFilesNeedRefresh;
    private boolean recoverWithoutMods;

    @Override
    protected void onCreate(Bundle savedInstanceState) {

        preferences = getSharedPreferences("com.twoshipfork.mm.prefs",Context.MODE_PRIVATE);

        updateCurrentDataRootPath();
        recoverWithoutMods = AndroidCrashReporter.install(this, getTargetRootFolder());

        if (hasStoragePermission()) {
            beginSetupOrChooseDataRoot();
        } else {
            requestStoragePermission();
        }

        super.onCreate(savedInstanceState);

        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debuggable && getIntent().getBooleanExtra("test_native_crash_report", false)) {
            nativeTestCrashReporter();
        }
        if (debuggable && getIntent().getBooleanExtra("test_java_crash_report", false)) {
            throw new IllegalStateException("Crash reporter verification");
        }

        setupControllerOverlay();
        applyImmersiveFullscreen();
        attachController();
    }

    @Override
    public void loadLibraries() {
        super.loadLibraries();
        nativeInstallCrashReporter(AndroidCrashReporter.getNativeReportFile().getAbsolutePath(),
                BuildConfig.VERSION_NAME);
    }

    private native void nativeInstallCrashReporter(String reportPath, String versionName);
    private native void nativeTestCrashReporter();

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveFullscreen();
        startPhoneGyro();
        // Si el permiso de almacenamiento llegó después de onCreate, carga ahora el archivo de controles.
        if (!touchLayoutFileLoaded && overlayView != null && buttonGroup != null && hasStoragePermission()) {
            if (importTouchLayoutFromFile()) restoreTouchLayout();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveFullscreen();
        }
    }

    private void applyImmersiveFullscreen() {
        Window window = getWindow();
        if (window == null) {
            return;
        }

        View decorView = window.getDecorView();
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        decorView.setSystemUiVisibility(flags);
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    public static void waitForSetupFromNative() {
        try {
            setupLatch.await();  // Block until setup is complete
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }

    public static String getDataRootPathFromNative() {
        return currentDataRootPath;
    }

    private void doVersionCheck(){
        int currentVersion = BuildConfig.VERSION_CODE;
        supportFilesNeedRefresh = !isSupportFilesMarkerCurrent() || !isSupportArchiveCurrent();
        preferences.edit().putInt("appVersion", currentVersion).apply();
    }

    private boolean isSupportArchiveCurrent() {
        File archive = new File(getTargetRootFolder(), SUPPORT_ARCHIVE);
        if (!archive.isFile() || !archiveContainsDefaultShader(archive)) {
            return false;
        }

        try (InputStream bundled = getAssets().open(SUPPORT_ARCHIVE);
             InputStream installed = new FileInputStream(archive)) {
            return Arrays.equals(digest(bundled), digest(installed));
        } catch (IOException | NoSuchAlgorithmException e) {
            Log.w("setupFiles", "Unable to verify support archive", e);
            return false;
        }
    }

    private byte[] digest(InputStream input) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            digest.update(buffer, 0, read);
        }
        return digest.digest();
    }

    private boolean archiveContainsDefaultShader(File archive) {
        try (ZipFile zip = new ZipFile(archive)) {
            return zip.getEntry(DEFAULT_SHADER) != null;
        } catch (IOException e) {
            return false;
        }
    }

    private File getSupportFilesMarkerFile(File targetRootFolder) {
        return new File(targetRootFolder, SUPPORT_FILES_VERSION_MARKER);
    }

    private boolean isSupportFilesMarkerCurrent() {
        File markerFile = getSupportFilesMarkerFile(getTargetRootFolder());
        if (!markerFile.exists()) {
            return false;
        }

        try (InputStream in = new java.io.FileInputStream(markerFile)) {
            byte[] buffer = new byte[(int) markerFile.length()];
            int read = in.read(buffer);
            if (read <= 0) {
                return false;
            }
            String markerVersion = new String(buffer, 0, read).trim();
            return markerVersion.equals(String.valueOf(BuildConfig.VERSION_CODE));
        } catch (IOException e) {
            Log.w("setupFiles", "Unable to read support files marker", e);
            return false;
        }
    }

    private void writeSupportFilesMarker(File targetRootFolder) throws IOException {
        File markerFile = getSupportFilesMarkerFile(targetRootFolder);
        try (OutputStream out = new FileOutputStream(markerFile)) {
            out.write(String.valueOf(BuildConfig.VERSION_CODE).getBytes());
        }
    }

    private void deleteIfExists(File file) {
        if (file.exists()) {
            if (file.delete()) {
                Log.i("deleteAssets", "Deleted file: " + file.getAbsolutePath());
            } else {
                Log.w("deleteAssets", "Failed to delete file: " + file.getAbsolutePath());
            }
        } else {
            Log.i("deleteAssets", "File not found (skipped): " + file.getAbsolutePath());
        }
    }

    private void deleteRecursiveIfExists(File dir) {
        if (dir.exists()) {
            deleteRecursive(dir);
            Log.i("deleteAssets", "Deleted directory: " + dir.getAbsolutePath());
        } else {
            Log.i("deleteAssets", "Directory not found (skipped): " + dir.getAbsolutePath());
        }
    }

    private void deleteRecursive(File fileOrDirectory) {
        if (fileOrDirectory.isDirectory()) {
            File[] children = fileOrDirectory.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        fileOrDirectory.delete();
    }

    private File getTargetRootFolder() {
        String configuredPath = preferences.getString(PREF_DATA_ROOT_PATH, null);
        if (configuredPath == null || configuredPath.isEmpty()) {
            return getDefaultDataRootFolder();
        }

        return new File(configuredPath);
    }

    private File getDefaultDataRootFolder() {
        if (BuildConfig.APPLICATION_ID.equals("com.twoshipfork.mm.performancetest") ||
                BuildConfig.APPLICATION_ID.equals("com.twoshipfork.mm.performancetestci")) {
            return new File(Environment.getExternalStorageDirectory(), "2S2H-performance-test");
        }
        return new File(Environment.getExternalStorageDirectory(), "2S2H");
    }

    private void updateCurrentDataRootPath() {
        currentDataRootPath = getTargetRootFolder().getAbsolutePath();
        Log.i("setupFiles", "Current data root: " + currentDataRootPath);
    }

    private void beginSetupOrChooseDataRoot() {
        if (!preferences.contains(PREF_DATA_ROOT_PATH)) {
            preferences.edit().putString(PREF_DATA_ROOT_PATH, getDefaultDataRootFolder().getAbsolutePath()).apply();
            updateCurrentDataRootPath();
        }

        beginSetupIfStorageReady();
    }

    private static class DataRootOption {
        final String label;
        final File folder;

        DataRootOption(String label, File folder) {
            this.label = label;
            this.folder = folder;
        }
    }

    private List<DataRootOption> getDataRootOptions() {
        Map<String, DataRootOption> options = new LinkedHashMap<>();
        File defaultFolder = getDefaultDataRootFolder();
        options.put(defaultFolder.getAbsolutePath(),
                new DataRootOption("Internal storage: " + defaultFolder.getAbsolutePath(), defaultFolder));

        File[] externalDirs = getExternalFilesDirs(null);
        if (externalDirs != null) {
            for (File externalDir : externalDirs) {
                if (externalDir == null || !Environment.isExternalStorageRemovable(externalDir)) {
                    continue;
                }

                File volumeRoot = getVolumeRootFromExternalFilesDir(externalDir);
                if (volumeRoot == null) {
                    continue;
                }

                File sdFolder = new File(volumeRoot, "2S2H");
                options.put(sdFolder.getAbsolutePath(),
                        new DataRootOption("SD card: " + sdFolder.getAbsolutePath(), sdFolder));
            }
        }

        return new ArrayList<>(options.values());
    }

    private File getVolumeRootFromExternalFilesDir(File externalDir) {
        String path = externalDir.getAbsolutePath();
        String suffix = "/Android/data/" + getPackageName() + "/files";
        int suffixIndex = path.indexOf(suffix);
        if (suffixIndex > 0) {
            return new File(path.substring(0, suffixIndex));
        }

        File parent = externalDir;
        for (int i = 0; i < 4 && parent != null; i++) {
            parent = parent.getParentFile();
        }
        return parent;
    }

    private void showDataRootChooser(boolean restartRequired) {
        List<DataRootOption> options = getDataRootOptions();

        if (options.size() < 2) {
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Change Data Folder")
                    .setMessage("No alternate writable data folder was found. Insert or mount an SD card and try again.")
                    .setPositiveButton("OK", null)
                    .setCancelable(true)
                    .show());
            return;
        }

        runOnUiThread(() -> {
            LinearLayout layout = new LinearLayout(this);
            layout.setOrientation(LinearLayout.VERTICAL);
            int padding = (int) (20 * getResources().getDisplayMetrics().density);
            layout.setPadding(padding, padding, padding, padding);

            TextView message = new TextView(this);
            message.setText("Choose where 2S2H stores saves, mods, settings, and support files.");
            message.setTextColor(Color.BLACK);
            layout.addView(message);

            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("Change Data Folder")
                    .setView(layout)
                    .setNegativeButton("Cancel", null)
                    .setCancelable(true)
                    .create();

            for (DataRootOption option : options) {
                Button optionButton = new Button(this);
                optionButton.setAllCaps(false);
                optionButton.setText(option.label);
                optionButton.setTextColor(Color.BLACK);
                optionButton.setOnClickListener((view) -> {
                    dialog.dismiss();
                    Executors.newSingleThreadExecutor()
                            .execute(() -> applyDataRootSelection(option.folder, restartRequired));
                });
                layout.addView(optionButton);
            }

            dialog.show();
        });
    }

    private void applyDataRootSelection(File targetRootFolder, boolean restartRequired) {
        File previousRoot = getTargetRootFolder();
        Log.i("setupFiles", "Changing data root from " + previousRoot.getAbsolutePath() +
                " to " + targetRootFolder.getAbsolutePath());
        preferences.edit().putString(PREF_DATA_ROOT_PATH, targetRootFolder.getAbsolutePath()).apply();
        updateCurrentDataRootPath();

        if (!ensureTargetRootFolderReady(targetRootFolder)) {
            preferences.edit().putString(PREF_DATA_ROOT_PATH, previousRoot.getAbsolutePath()).apply();
            updateCurrentDataRootPath();
            showSetupFailure("The selected data folder is not writable.");
            return;
        }

        boolean willMigrateData = shouldMigrateExistingRoot(previousRoot, targetRootFolder) ||
                shouldMigrateExistingRoot(getDefaultDataRootFolder(), targetRootFolder);
        if (willMigrateData) {
            showDataRootMigrationDialog();
        }
        migrateExistingRootIfNeeded(previousRoot, targetRootFolder);
        migrateExistingRootIfNeeded(getDefaultDataRootFolder(), targetRootFolder);
        if (willMigrateData) {
            dismissDataRootMigrationDialog();
        }

        if (restartRequired) {
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Restart Required")
                    .setMessage("2S2H will use the new data folder after restarting. Existing data was copied when needed; the old folder was left in place.")
                    .setCancelable(false)
                    .setPositiveButton("Close App", (dialog, which) -> finish())
                    .show());
            return;
        }

        beginSetupIfStorageReady();
    }

    private void showDataRootMigrationDialog() {
        runOnUiThread(() -> {
            if (dataRootMigrationDialog != null && dataRootMigrationDialog.isShowing()) {
                return;
            }

            LinearLayout layout = new LinearLayout(this);
            layout.setOrientation(LinearLayout.VERTICAL);
            int padding = (int) (20 * getResources().getDisplayMetrics().density);
            layout.setPadding(padding, padding, padding, padding);

            ProgressBar progressBar = new ProgressBar(this);
            progressBar.setIndeterminate(true);
            layout.addView(progressBar);

            TextView message = new TextView(this);
            message.setText("Copying saves, mods, settings, and support files. This may take a few minutes.");
            message.setTextColor(Color.BLACK);
            layout.addView(message);

            dataRootMigrationDialog = new AlertDialog.Builder(this)
                    .setTitle("Moving Data Folder")
                    .setView(layout)
                    .setCancelable(false)
                    .create();
            dataRootMigrationDialog.show();
        });
    }

    private void dismissDataRootMigrationDialog() {
        runOnUiThread(() -> {
            if (dataRootMigrationDialog != null && dataRootMigrationDialog.isShowing()) {
                dataRootMigrationDialog.dismiss();
            }
            dataRootMigrationDialog = null;
        });
    }

    private void showSetupProgressDialog(String title, String text) {
        runOnUiThread(() -> {
            if (setupProgressDialog != null && setupProgressDialog.isShowing()) {
                return;
            }

            LinearLayout layout = new LinearLayout(this);
            layout.setOrientation(LinearLayout.VERTICAL);
            int padding = (int) (20 * getResources().getDisplayMetrics().density);
            layout.setPadding(padding, padding, padding, padding);

            ProgressBar progressBar = new ProgressBar(this);
            progressBar.setIndeterminate(true);
            layout.addView(progressBar);

            TextView message = new TextView(this);
            message.setText(text);
            message.setTextColor(Color.BLACK);
            layout.addView(message);

            setupProgressDialog = new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setView(layout)
                    .setCancelable(false)
                    .create();
            setupProgressDialog.show();
        });
    }

    private void dismissSetupProgressDialog() {
        runOnUiThread(() -> {
            if (setupProgressDialog != null && setupProgressDialog.isShowing()) {
                setupProgressDialog.dismiss();
            }
            setupProgressDialog = null;
        });
    }

    private void migrateExistingRootIfNeeded(File sourceRoot, File targetRoot) {
        if (!shouldMigrateExistingRoot(sourceRoot, targetRoot)) {
            return;
        }

        try {
            Log.i("setupFiles", "Copying existing data from " + sourceRoot.getAbsolutePath() +
                    " to " + targetRoot.getAbsolutePath());
            AssetCopyUtil.copyDirectoryContentsNoOverwrite(sourceRoot, targetRoot);
            Log.i("setupFiles", "Copied existing data from: " + sourceRoot.getAbsolutePath());
        } catch (IOException e) {
            Log.e("setupFiles", "Failed to copy existing data from: " + sourceRoot.getAbsolutePath(), e);
            runOnUiThread(() -> Toast.makeText(this, "Could not copy existing data", Toast.LENGTH_LONG).show());
        }
    }

    private boolean shouldMigrateExistingRoot(File sourceRoot, File targetRoot) {
        return sourceRoot != null && targetRoot != null &&
                !sourceRoot.getAbsolutePath().equals(targetRoot.getAbsolutePath()) &&
                sourceRoot.isDirectory() && isDirectoryEmpty(targetRoot);
    }

    private boolean isDirectoryEmpty(File directory) {
        File[] files = directory.listFiles();
        return files == null || files.length == 0;
    }

    private void beginSetupIfStorageReady() {
        updateCurrentDataRootPath();
        File targetRootFolder = getTargetRootFolder();
        Log.i("setupFiles", "Beginning setup for data root: " + targetRootFolder.getAbsolutePath());
        if (!ensureTargetRootFolderReady(targetRootFolder)) {
            showStorageAccessFailure();
            return;
        }

        if (recoverWithoutMods) {
            File safeModeMarker = new File(targetRootFolder, SAFE_MODE_MARKER);
            try (OutputStream out = new FileOutputStream(safeModeMarker, false)) {
                out.write(String.valueOf(System.currentTimeMillis()).getBytes());
                Toast.makeText(this, "Previous startup failed. Mods will be skipped once.", Toast.LENGTH_LONG).show();
            } catch (IOException e) {
                Log.w("setupFiles", "Unable to enable recovery startup", e);
            }
            recoverWithoutMods = false;
        }

        doVersionCheck();
        checkAndSetupFiles();
    }

    // Check if storage permission is granted
    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }

        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        == PackageManager.PERMISSION_GRANTED;
    }

    private boolean ensureTargetRootFolderReady(File targetRootFolder) {
        if (!isExternalStorageWritable() || !hasStoragePermission()) {
            return false;
        }

        if (!targetRootFolder.exists() && !targetRootFolder.mkdirs()) {
            Log.e("setupFiles", "Failed to create root folder: " + targetRootFolder.getAbsolutePath());
            return false;
        }

        if (!targetRootFolder.isDirectory() || !targetRootFolder.canWrite()) {
            Log.e("setupFiles", "Root folder is not writable: " + targetRootFolder.getAbsolutePath());
            return false;
        }

        File probeFile = new File(targetRootFolder, ".write_test");
        try (OutputStream out = new FileOutputStream(probeFile)) {
            out.write(0);
        } catch (IOException e) {
            Log.e("setupFiles", "Write probe failed for: " + targetRootFolder.getAbsolutePath(), e);
            return false;
        }

        if (probeFile.exists() && !probeFile.delete()) {
            Log.w("setupFiles", "Failed to delete write probe: " + probeFile.getAbsolutePath());
        }

        return true;
    }

    private static final int STORAGE_PERMISSION_REQUEST_CODE = 2296;
    private static final int FILE_PICKER_REQUEST_CODE = 0;

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ → MANAGE_EXTERNAL_STORAGE
            if (!Environment.isExternalStorageManager()) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, STORAGE_PERMISSION_REQUEST_CODE);
            } else {
                beginSetupOrChooseDataRoot();
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // Android 6–10 → request READ/WRITE at runtime
            ActivityCompat.requestPermissions(this,
                    new String[]{
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                    },
                    STORAGE_PERMISSION_REQUEST_CODE);
        } else {
            // Below Android 6 → permissions granted at install time
            beginSetupOrChooseDataRoot();
        }
    }

    public void checkAndSetupFiles() {
        File targetRootFolder = getTargetRootFolder();
        File assetsFolder = new File(targetRootFolder, "assets");
        File shipOtrFile = new File(targetRootFolder, "2ship.o2r");

        boolean isMissingAssets = !assetsFolder.exists() || assetsFolder.listFiles() == null || assetsFolder.listFiles().length == 0;
        boolean isMissingShipOtr = !shipOtrFile.exists();

        if (!targetRootFolder.exists() || isMissingAssets || isMissingShipOtr || supportFilesNeedRefresh) {
            new AlertDialog.Builder(this)
                    .setTitle("Setup Required")
                    .setMessage("Some required files are missing. The app will create them now. This can take a few minutes on SD cards.")
                    .setCancelable(false)
                    .setPositiveButton("OK", (dialog, which) -> {
                        Executors.newSingleThreadExecutor().execute(() -> {
                            showSetupProgressDialog("Preparing Data Folder",
                                    "Copying required support files. Please keep 2S2H open; SD cards may take a few minutes.");
                            setupFilesInBackground(targetRootFolder);
                        });
                    })
                    .show();
        } else {
            // No setup needed, still need to count down
            setupLatch.countDown();
        }
    }


    private void setupFilesInBackground(File targetRootFolder) {
        boolean setupFailed = false;
        Log.i("setupFiles", "Copying support files to: " + targetRootFolder.getAbsolutePath());

        if (!ensureTargetRootFolderReady(targetRootFolder)) {
            dismissSetupProgressDialog();
            showStorageAccessFailure();
            return;
        }

        migrateLegacyAppDataIfNeeded(targetRootFolder);

        // Ensure root folder exists
        if (!targetRootFolder.exists()) {
            if (!targetRootFolder.mkdirs()) {
                Log.e("setupFiles", "Failed to create root folder");
                dismissSetupProgressDialog();
                showSetupFailure("Failed to create the 2S2H folder.");
                return;
            }
        }

        // Always ensure mods folder exists
        File targetModsDir = new File(targetRootFolder, "mods");
        if (!targetModsDir.exists() && !targetModsDir.mkdirs()) {
            dismissSetupProgressDialog();
            showSetupFailure("Failed to create the mods folder.");
            return;
        }

        // Copy assets/ from internal
        File targetAssetsDir = new File(targetRootFolder, "assets");
        try {
            if (supportFilesNeedRefresh) {
                deleteRecursiveIfExists(targetAssetsDir);
            }
            if (!targetAssetsDir.exists() && !targetAssetsDir.mkdirs()) {
                throw new IOException("Failed to create assets folder: " + targetAssetsDir.getAbsolutePath());
            }
            AssetCopyUtil.copyAssetsToExternal(this, "assets", targetAssetsDir.getAbsolutePath());
            runOnUiThread(() -> Toast.makeText(this, "Assets copied", Toast.LENGTH_SHORT).show());
        } catch (IOException e) {
            e.printStackTrace();
            setupFailed = true;
            runOnUiThread(() -> Toast.makeText(this, "Error copying assets", Toast.LENGTH_LONG).show());
        }

        File targetShipOtrFile = new File(targetRootFolder, SUPPORT_ARCHIVE);
        File temporaryShipOtrFile = new File(targetRootFolder, SUPPORT_ARCHIVE + ".new");
        try {
            try (InputStream in = getAssets().open(SUPPORT_ARCHIVE);
                 FileOutputStream out = new FileOutputStream(temporaryShipOtrFile, false)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.getFD().sync();
            }
            if (!archiveContainsDefaultShader(temporaryShipOtrFile)) {
                throw new IOException("Bundled support archive is missing the default shader");
            }
            replaceSupportArchive(temporaryShipOtrFile, targetShipOtrFile);
            runOnUiThread(() -> Toast.makeText(this, "Support archive copied", Toast.LENGTH_SHORT).show());
        } catch (IOException e) {
            e.printStackTrace();
            setupFailed = true;
            runOnUiThread(() -> Toast.makeText(this, "Error copying support archive", Toast.LENGTH_LONG).show());
        }

        if (setupFailed) {
            dismissSetupProgressDialog();
            showSetupFailure("Required support files could not be copied. Please install a complete APK build.");
            return;
        }

        try {
            writeSupportFilesMarker(targetRootFolder);
        } catch (IOException e) {
            Log.e("setupFiles", "Failed to write support files marker", e);
            dismissSetupProgressDialog();
            showSetupFailure("Required support files could not be finalized.");
            return;
        }

        dismissSetupProgressDialog();
        supportFilesNeedRefresh = false;
        setupLatch.countDown();
    }

    private void replaceSupportArchive(File replacement, File target) throws IOException {
        File backup = new File(target.getParentFile(), target.getName() + ".old");
        deleteIfExists(backup);

        if (target.exists() && !target.renameTo(backup)) {
            throw new IOException("Unable to preserve the existing support archive");
        }
        if (!replacement.renameTo(target)) {
            if (backup.exists() && !backup.renameTo(target)) {
                Log.e("setupFiles", "Unable to restore the previous support archive");
            }
            throw new IOException("Unable to activate the new support archive");
        }
        deleteIfExists(backup);
    }

    private void migrateLegacyAppDataIfNeeded(File targetRootFolder) {
        if (preferences.getBoolean(PREF_LEGACY_DATA_MIGRATION_COMPLETE, false)) {
            return;
        }

        File sourceOldRoot = getExternalFilesDir(null);
        File sourceSavesDir = sourceOldRoot == null ? null : new File(sourceOldRoot, "saves");
        if (sourceOldRoot == null || sourceSavesDir == null || !sourceSavesDir.isDirectory()) {
            preferences.edit().putBoolean(PREF_LEGACY_DATA_MIGRATION_COMPLETE, true).apply();
            return;
        }

        Log.i("setupFiles", "Migrating old data without overwriting current files: " + sourceOldRoot.getAbsolutePath());

        File[] sourceFiles = sourceOldRoot.listFiles();
        if (sourceFiles != null) {
            for (File file : sourceFiles) {
                String name = file.getName();
                if (name.equals("assets") || name.equals("2ship.o2r") || name.equals("mm.o2r")) {
                    continue;
                }

                File dest = new File(targetRootFolder, name);
                try {
                    if (file.isDirectory()) {
                        AssetCopyUtil.copyDirectoryNoOverwrite(file, dest);
                    } else {
                        AssetCopyUtil.copyFileNoOverwrite(file, dest);
                    }
                    Log.i("setupFiles", "Migrated missing legacy data: " + name);
                } catch (IOException e) {
                    Log.e("setupFiles", "Failed to migrate legacy data: " + name, e);
                }
            }
        }

        preferences.edit().putBoolean(PREF_LEGACY_DATA_MIGRATION_COMPLETE, true).apply();
        runOnUiThread(() -> Toast.makeText(this, "Existing save data checked", Toast.LENGTH_SHORT).show());
    }

    private void showSetupFailure(String message) {
        runOnUiThread(() -> new AlertDialog.Builder(this)
                .setTitle("Setup Failed")
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("Close", (dialog, which) -> finish())
                .show());
    }




    private native void nativeHandleSelectedFile(String filePath);

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == FILE_PICKER_REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            // Handle file selection
            Uri selectedFileUri = data.getData();
            String fileName = "MM.z64";

            File destinationDirectory = getTargetRootFolder();
            File destinationFile = new File(destinationDirectory, fileName);

            if (selectedFileUri != null && ensureTargetRootFolderReady(destinationDirectory)) {
                try {
                    InputStream in = getContentResolver().openInputStream(selectedFileUri);
                    OutputStream out = new FileOutputStream(destinationFile);

                    byte[] buffer = new byte[4096];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                    }

                    in.close();
                    out.close();
                } catch (IOException e) {
                    e.printStackTrace();
                    showSetupFailure("The selected file could not be copied into the 2S2H folder.");
                    return;
                }
            } else {
                showStorageAccessFailure();
                return;
            }

            // Now pass the path of the file in the new folder
            nativeHandleSelectedFile(destinationFile.getPath());

        } else if (requestCode == STORAGE_PERMISSION_REQUEST_CODE) {
            // Handle MANAGE_EXTERNAL_STORAGE result
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (Environment.isExternalStorageManager()) {
                    beginSetupOrChooseDataRoot();
                } else {
                    Toast.makeText(this, "Storage permission is required to access files.", Toast.LENGTH_LONG).show();
                }
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == STORAGE_PERMISSION_REQUEST_CODE) {
            if (hasStoragePermission()) {
                beginSetupOrChooseDataRoot();
            } else {
                showStorageAccessFailure();
            }
        }
    }

    private void showStorageAccessFailure() {
        runOnUiThread(() -> new AlertDialog.Builder(this)
                .setTitle("Storage Permission Required")
                .setMessage("The app needs file access to create and update the 2S2H folder. Please grant storage access and try again.")
                .setCancelable(false)
                .setPositiveButton("Open Settings", (dialog, which) -> requestStoragePermission())
                .setNegativeButton("Close", (dialog, which) -> finish())
                .show());
    }


    public void openFilePicker() {
        // Create an Intent to open the file picker dialog
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");

        // Start the file picker dialog
        startActivityForResult(intent, 0);
    }

    public void changeDataFolderFromNative() {
        showDataRootChooser(true);
    }

    public String getAndroidVersionFromNative() {
        String release = Build.VERSION.RELEASE;
        if (release == null || release.isEmpty()) {
            return "Android API " + Build.VERSION.SDK_INT;
        }

        return "Android " + release + " (API " + Build.VERSION.SDK_INT + ")";
    }

    // Check if external storage is available and writable
    private boolean isExternalStorageWritable() {
        String state = Environment.getExternalStorageState();
        return Environment.MEDIA_MOUNTED.equals(state);
    }


    // Giroscopio del teléfono -> puente nativo para apuntar en primera persona.
    private native void nativeSetPhoneGyro(float pitch, float yaw);
    private SensorManager phoneSensorManager;
    private Sensor phoneGyroSensor;
    private final SensorEventListener phoneGyroListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent e) {
            // Reorienta la velocidad angular del dispositivo a los ejes de la pantalla.
            float x = e.values[0], y = e.values[1];
            float pitch, yaw; // pitch: eje horizontal de la pantalla, yaw: eje vertical
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            switch (rotation) {
                case Surface.ROTATION_90:  pitch = y;  yaw = -x; break;
                case Surface.ROTATION_270: pitch = -y; yaw = x;  break;
                case Surface.ROTATION_180: pitch = -x; yaw = -y; break;
                default:                   pitch = x;  yaw = y;  break;
            }
            try {
                nativeSetPhoneGyro(pitch, yaw);
            } catch (UnsatisfiedLinkError ignored) {
            }
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    };

    private void startPhoneGyro() {
        try {
            if (phoneSensorManager == null) phoneSensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            if (phoneSensorManager == null) return;
            if (phoneGyroSensor == null) phoneGyroSensor = phoneSensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            if (phoneGyroSensor != null) {
                phoneSensorManager.registerListener(phoneGyroListener, phoneGyroSensor, SensorManager.SENSOR_DELAY_GAME);
            }
        } catch (Exception ignored) {
        }
    }

    private void stopPhoneGyro() {
        try {
            if (phoneSensorManager != null) phoneSensorManager.unregisterListener(phoneGyroListener);
            nativeSetPhoneGyro(0.0f, 0.0f);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onPause() {
        stopPhoneGyro();
        super.onPause();
    }

    public native void attachController();
    public native void detachController();
    public native void nativeGamepadBackPressed();
    // Native method for setting button state
    public native void setButton(int button, boolean value);
    public native void setCameraState(int axis, float value);

    // Native method for setting joystick axis value
    public native void setAxis(int axis, short value);

    private Button button1, button2, button3, button4;
    private Button buttonA, buttonB, buttonX, buttonY;
    private Button buttonDpadUp, buttonDpadDown, buttonDpadLeft, buttonDpadRight;
    private Button buttonLB, buttonRB, buttonZL, buttonZR, buttonStart, buttonBack;
    private Button buttonToggle;
    private FrameLayout leftJoystick;
    private ImageView leftJoystickKnob;
    private View overlayView;
    private ViewGroup buttonGroup;
    private int leftStickPointerId = MotionEvent.INVALID_POINTER_ID;
    private int rightStickPointerId = MotionEvent.INVALID_POINTER_ID;
    private float leftStickStartX;
    private float leftStickStartY;
    private float leftStickFixedX = Float.NaN;
    private float leftStickFixedY = Float.NaN;
    private float rightStickStartX;
    private float rightStickStartY;
    private FrameLayout touchLeftArea, touchRightArea;
    private Button editControlsButton;
    private boolean controlEditMode = false;
    private final ArrayList<View> editableControls = new ArrayList<>();
    private final ArrayList<String> editableControlNames = new ArrayList<>();

    // Function to set up the controller overlay (inflate layout and initialize buttons)
    private void setupControllerOverlay() {
        View contentView = getContentView();
        if (!(contentView instanceof ViewGroup)) {
            Log.e("MainActivity", "SDL content view is unavailable; skipping controller overlay setup");
            return;
        }

        // Inflate the touchcontrol_overlay layout
        LayoutInflater inflater = (LayoutInflater) getSystemService(LAYOUT_INFLATER_SERVICE);
        overlayView = inflater.inflate(R.layout.touchcontrol_overlay, null);

        // Set layout params for overlayView to control positioning and sizing
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        );
        overlayView.setLayoutParams(layoutParams);
        // Add overlay view to the main layout (you may need to add it to a container like FrameLayout)
        ViewGroup view = (ViewGroup) contentView;
        view.addView(overlayView);

        buttonGroup = overlayView.findViewById(R.id.button_group);

        buttonA = overlayView.findViewById(R.id.buttonA);
        buttonB = overlayView.findViewById(R.id.buttonB);
        buttonX = overlayView.findViewById(R.id.buttonX);
        buttonY = overlayView.findViewById(R.id.buttonY);
        applyTouchFaceButtonLayout(preferences.getInt(
                PREF_TOUCH_FACE_BUTTON_LAYOUT, TOUCH_FACE_BUTTON_LAYOUT_ABXY));

        buttonDpadUp = overlayView.findViewById(R.id.buttonDpadUp);
        buttonDpadDown = overlayView.findViewById(R.id.buttonDpadDown);
        buttonDpadLeft = overlayView.findViewById(R.id.buttonDpadLeft);
        buttonDpadRight = overlayView.findViewById(R.id.buttonDpadRight);

        buttonLB = overlayView.findViewById(R.id.buttonLB);
        buttonRB = overlayView.findViewById(R.id.buttonRB);
        buttonZL = overlayView.findViewById(R.id.buttonZL);
        buttonZR = overlayView.findViewById(R.id.buttonZR);

        buttonStart = overlayView.findViewById(R.id.buttonStart);
        buttonBack = overlayView.findViewById(R.id.buttonBack);

        buttonToggle = overlayView.findViewById(R.id.buttonToggle);

        // Initialize joysticks and joystick knobs from the inflated layout
        leftJoystick = overlayView.findViewById(R.id.left_joystick);
        leftJoystickKnob = overlayView.findViewById(R.id.left_joystick_knob);

        FrameLayout leftScreenArea = overlayView.findViewById(R.id.left_screen_area);
        FrameLayout rightScreenArea = overlayView.findViewById(R.id.right_screen_area);
        touchLeftArea = leftScreenArea;
        touchRightArea = rightScreenArea;

        installButtonTouchListeners();

        setupFloatingJoystick(leftScreenArea);
        setupJoystick(leftJoystick, leftJoystickKnob, true);
        setupLookAround(rightScreenArea);

        setupToggleButton(buttonToggle,buttonGroup);
        setupTouchLayoutEditor();
        importTouchLayoutFromFile();
        restoreTouchLayout();
        overlayView.post(() -> {
            restoreTouchLayout();
            ensureFixedJoystickVisible();
            if (hasStoragePermission() && !getTouchLayoutFile().exists()) exportTouchLayoutToFile();
        });
        ensureFixedJoystickVisible();
        applyTouchLeftStickMode();
        applyTouchControlsVisibility();

    }

    // ===== Editor de controles táctiles (misma edición que la versión de Ocarina) =====
    // Botón ✎: activa el modo edición. Arrastra un control para moverlo; tócalo para ajustar
    // tamaño y opacidad. Mantén pulsado ✎ para restablecer. Pulsa ✓ para guardar.
    private final Map<View, float[]> touchDefaults = new HashMap<>();

    private void captureTouchDefaults(ViewGroup parent) {
        if (parent == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View c = parent.getChildAt(i);
            if (c.getId() != View.NO_ID) {
                touchDefaults.put(c, new float[] { c.getTranslationX(), c.getTranslationY(), c.getScaleX(), c.getAlpha() });
            }
            if (c instanceof ViewGroup && c != leftJoystick) captureTouchDefaults((ViewGroup) c);
        }
    }

    private void setupTouchLayoutEditor() {
        if (!(overlayView instanceof ViewGroup)) return;
        disableTouchControlClipping(overlayView);
        captureTouchDefaults(buttonGroup);
        int[] ids = { R.id.left_joystick, R.id.buttonLB, R.id.buttonRB, R.id.buttonZL, R.id.buttonZR,
                R.id.buttonDpadUp, R.id.buttonDpadDown, R.id.buttonDpadLeft, R.id.buttonDpadRight,
                R.id.buttonA, R.id.buttonB, R.id.buttonX, R.id.buttonY,
                R.id.buttonStart, R.id.buttonBack,
                R.id.buttonCRightUp, R.id.buttonCRightDown, R.id.buttonCRightLeft, R.id.buttonCRightRight };
        String[] names = { "Joystick izquierdo", "L", "R", "ZL", "ZR",
                "Cruceta (D-pad)", "Cruceta (D-pad)", "Cruceta (D-pad)", "Cruceta (D-pad)",
                "A", "B", "X", "Y", "Start", "Back",
                "C arriba", "C abajo", "C izquierda", "C derecha" };
        editableControls.clear();
        editableControlNames.clear();
        for (int i = 0; i < ids.length; i++) {
            View v = overlayView.findViewById(ids[i]);
            if (v != null) { editableControls.add(v); editableControlNames.add(names[i]); }
        }
        editControlsButton = overlayView.findViewById(R.id.buttonEditControls);
        if (editControlsButton == null) return;
        editControlsButton.setOnClickListener(v -> setControlEditMode(!controlEditMode));
        editControlsButton.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this).setTitle("Controles táctiles")
                    .setMessage("Restablecerá la posición, tamaño y opacidad de todos los controles.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Restablecer", (d, w) -> resetTouchLayout()).show();
            return true;
        });
    }

    private void setControlEditMode(boolean enabled) {
        controlEditMode = enabled;
        editControlsButton.setText(enabled ? "✓" : "✎");
        editControlsButton.setContentDescription(enabled ? "Guardar controles" : "Editar controles");
        if (enabled) {
            // Suelta cualquier dedo/botón activo y oculta las zonas de joystick y cámara.
            // No usar resetLeftStick(): oculta el joystick (INVISIBLE) y entonces no se podría editar.
            leftStickPointerId = MotionEvent.INVALID_POINTER_ID;
            setAxis(ControllerButtons.AXIS_LX, (short) 0);
            setAxis(ControllerButtons.AXIS_LY, (short) 0);
            resetRightTouch();
            if (leftJoystick != null) {
                leftJoystick.setVisibility(View.VISIBLE);
                leftJoystick.setEnabled(true);
                if (leftJoystickKnob != null) {
                    leftJoystickKnob.setVisibility(View.VISIBLE);
                    leftJoystickKnob.setX(leftJoystick.getWidth() / 2.0f - leftJoystickKnob.getWidth() / 2.0f);
                    leftJoystickKnob.setY(leftJoystick.getHeight() / 2.0f - leftJoystickKnob.getHeight() / 2.0f);
                }
            }
            for (Integer id : new ArrayList<>(slidingActiveButtons.keySet())) releaseSlidingPointer(id);
            slidingOwnedPointers.clear();
            if (touchLeftArea != null) touchLeftArea.setVisibility(View.GONE);
            if (touchRightArea != null) touchRightArea.setVisibility(View.GONE);
            for (int i = 0; i < editableControls.size(); i++) installEditorTouch(editableControls.get(i), i);
            Toast.makeText(this, "Arrastra los controles. Toca uno para ajustar tamaño y opacidad.", Toast.LENGTH_LONG).show();
        } else {
            for (View c : editableControls) saveTouchControls(c);
            installButtonTouchListeners();
            if (leftJoystick != null) setupJoystick(leftJoystick, leftJoystickKnob, true);
            if (touchLeftArea != null) touchLeftArea.setVisibility(View.VISIBLE);
            if (touchRightArea != null) touchRightArea.setVisibility(View.VISIBLE);
            ensureFixedJoystickVisible();
            exportTouchLayoutToFile();
            Toast.makeText(this, "Distribución guardada (" + getTouchLayoutFile().getName() + ")", Toast.LENGTH_SHORT).show();
        }
    }

    private void resetTouchLayout() {
        SharedPreferences.Editor ed = preferences.edit();
        for (View c : editableControls) {
            for (View m : getControlTransformViews(c)) {
                ed.remove(touchControlPreferenceKey(m, "tx")).remove(touchControlPreferenceKey(m, "ty"))
                  .remove(touchControlPreferenceKey(m, "scale")).remove(touchControlPreferenceKey(m, "alpha"));
                float[] d = touchDefaults.get(m);
                if (d != null) {
                    m.setTranslationX(d[0]); m.setTranslationY(d[1]);
                    setTouchControlScale(m, d[2]); m.setAlpha(d[3]);
                }
            }
        }
        ed.apply();
        exportTouchLayoutToFile();
    }

    // La cruceta (imagen + 4 botones) se mueve, escala y atenúa como un solo control.
    private boolean isDpadMember(View v) {
        int id = v.getId();
        return id == R.id.buttonDpadUp || id == R.id.buttonDpadDown
                || id == R.id.buttonDpadLeft || id == R.id.buttonDpadRight;
    }

    private List<View> getControlTransformViews(View control) {
        if (isDpadMember(control)) {
            ArrayList<View> group = new ArrayList<>();
            View cross = overlayView.findViewById(R.id.imageView);
            if (cross != null) group.add(cross);
            group.add(buttonDpadUp); group.add(buttonDpadDown);
            group.add(buttonDpadLeft); group.add(buttonDpadRight);
            return group;
        }
        ArrayList<View> single = new ArrayList<>();
        single.add(control);
        return single;
    }

    private void saveTouchControls(View control) {
        for (View m : getControlTransformViews(control)) saveTouchControl(m);
    }

    private void installEditorTouch(View v, int index) {
        v.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY, lastRawX, lastRawY;
            boolean moved;
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX(); downRawY = e.getRawY();
                        lastRawX = downRawX; lastRawY = downRawY; moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX, dy = e.getRawY() - downRawY;
                        if (Math.abs(dx) + Math.abs(dy) > dpToPixels(4)) moved = true;
                        float stepX = e.getRawX() - lastRawX, stepY = e.getRawY() - lastRawY;
                        for (View m : getControlTransformViews(view)) {
                            m.setTranslationX(m.getTranslationX() + stepX);
                            m.setTranslationY(m.getTranslationY() + stepY);
                        }
                        lastRawX = e.getRawX(); lastRawY = e.getRawY();
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!moved) showControlAdjustDialog(view, index);
                        saveTouchControls(view);
                        exportTouchLayoutToFile();
                        return true;
                }
                return true;
            }
        });
    }

    private void showControlAdjustDialog(View control, int index) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 12, 32, 4);
        TextView sizeLabel = new TextView(this); TextView alphaLabel = new TextView(this);
        SeekBar size = new SeekBar(this); size.setMax(150);
        SeekBar alpha = new SeekBar(this); alpha.setMax(100);
        size.setProgress(Math.max(0, Math.min(150, Math.round((control.getScaleX() - 0.5f) * 100))));
        alpha.setProgress(Math.round(control.getAlpha() * 100));
        sizeLabel.setText("Tamaño: " + Math.round(control.getScaleX() * 100) + "%");
        alphaLabel.setText("Opacidad: " + Math.round(control.getAlpha() * 100) + "%");
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int p, boolean u) {
                float sc = 0.5f + p / 100f;
                for (View m : getControlTransformViews(control)) setTouchControlScale(m, sc);
                sizeLabel.setText("Tamaño: " + Math.round(sc * 100) + "%");
            }
            public void onStartTrackingTouch(SeekBar b) {} public void onStopTrackingTouch(SeekBar b) {}
        });
        alpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int p, boolean u) {
                float a = Math.max(0.1f, p / 100f);
                for (View m : getControlTransformViews(control)) m.setAlpha(a);
                alphaLabel.setText("Opacidad: " + p + "%");
            }
            public void onStartTrackingTouch(SeekBar b) {} public void onStopTrackingTouch(SeekBar b) {}
        });
        layout.addView(sizeLabel); layout.addView(size); layout.addView(alphaLabel); layout.addView(alpha);
        new AlertDialog.Builder(this).setTitle(editableControlNames.get(index)).setView(layout)
                .setPositiveButton("Aceptar", (d, w) -> { saveTouchControls(control); exportTouchLayoutToFile(); }).show();
    }

    private void disableTouchControlClipping(View view) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            group.setClipChildren(false);
            group.setClipToPadding(false);
            for (int i = 0; i < group.getChildCount(); i++) disableTouchControlClipping(group.getChildAt(i));
        }
    }

    private String touchKey(String name, String suffix) {
        return "touchEditor_" + name + "_" + suffix;
    }

    private String touchControlName(View view) {
        try { return getResources().getResourceEntryName(view.getId()); }
        catch (Exception e) { return "control_" + view.getId(); }
    }

    private String touchControlPreferenceKey(View view, String suffix) {
        return touchKey(touchControlName(view), suffix);
    }

    private void saveTouchControl(View view) {
        touchBaseScale.put(view, view.getScaleX());
        // New key names ("tx"/"ty") so stale absolute x/y values saved by older builds are ignored.
        preferences.edit()
                .putFloat(touchControlPreferenceKey(view, "tx"), view.getTranslationX())
                .putFloat(touchControlPreferenceKey(view, "ty"), view.getTranslationY())
                .putFloat(touchControlPreferenceKey(view, "scale"), view.getScaleX())
                .putFloat(touchControlPreferenceKey(view, "alpha"), view.getAlpha())
                .apply();
    }

    private void restoreTouchLayout() {
        restoreTouchLayoutRecursive(buttonGroup);
    }

    private void restoreTouchLayoutRecursive(ViewGroup parent) {
        if (parent == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child.getId() != View.NO_ID) {
                String xKey = touchControlPreferenceKey(child, "tx");
                String yKey = touchControlPreferenceKey(child, "ty");
                if (preferences.contains(xKey)) child.setTranslationX(preferences.getFloat(xKey, child.getTranslationX()));
                if (preferences.contains(yKey)) child.setTranslationY(preferences.getFloat(yKey, child.getTranslationY()));
                String sKey = touchControlPreferenceKey(child, "scale");
                if (preferences.contains(sKey)) setTouchControlScale(child, preferences.getFloat(sKey, 1.0f));
                String aKey = touchControlPreferenceKey(child, "alpha");
                if (preferences.contains(aKey)) child.setAlpha(preferences.getFloat(aKey, child.getAlpha()));
            }
            if (child instanceof ViewGroup && child != leftJoystick) restoreTouchLayoutRecursive((ViewGroup) child);
        }
    }

    // ===== Persistencia en <carpeta 2S2H>/touch_controls.json =====
    // SharedPreferences se borra al desinstalar la app; la carpeta 2S2H no. Copia el archivo de
    // vuelta a esa carpeta y la distribución (posición, tamaño y opacidad) se restaura sola.
    private static final String TOUCH_LAYOUT_FILE = "touch_controls.json";
    private boolean touchLayoutFileLoaded = false;

    private File getTouchLayoutFile() {
        return new File(getTargetRootFolder(), TOUCH_LAYOUT_FILE);
    }

    private ArrayList<View> getAllEditableMembers() {
        ArrayList<View> all = new ArrayList<>();
        for (View c : editableControls) for (View m : getControlTransformViews(c)) if (!all.contains(m)) all.add(m);
        return all;
    }

    /** Lee el archivo (si existe) y lo vuelca en SharedPreferences. Devuelve true si cargó algo. */
    private boolean importTouchLayoutFromFile() {
        try {
            if (!hasStoragePermission()) return false;
            File f = getTouchLayoutFile();
            if (!f.isFile()) return false;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            }
            JSONObject controls = new JSONObject(bos.toString("UTF-8")).optJSONObject("controls");
            if (controls == null) return false;
            SharedPreferences.Editor ed = preferences.edit();
            java.util.Iterator<String> it = controls.keys();
            while (it.hasNext()) {
                String name = it.next();
                JSONObject c = controls.getJSONObject(name);
                ed.putFloat(touchKey(name, "tx"), (float) c.getDouble("x"));
                ed.putFloat(touchKey(name, "ty"), (float) c.getDouble("y"));
                ed.putFloat(touchKey(name, "scale"), (float) c.getDouble("scale"));
                ed.putFloat(touchKey(name, "alpha"), (float) c.getDouble("opacity"));
            }
            ed.apply();
            touchLayoutFileLoaded = true;
            Log.i("2S2H", "Touch layout loaded from " + f.getAbsolutePath());
            return true;
        } catch (Exception e) {
            Log.w("2S2H", "Could not load touch layout file", e);
            return false;
        }
    }

    /** Escribe la distribución actual en el archivo. */
    private void exportTouchLayoutToFile() {
        try {
            if (!hasStoragePermission() || overlayView == null) return;
            File f = getTouchLayoutFile();
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            JSONObject controls = new JSONObject();
            for (View m : getAllEditableMembers()) {
                JSONObject c = new JSONObject();
                c.put("x", m.getTranslationX());
                c.put("y", m.getTranslationY());
                c.put("scale", m.getScaleX());
                c.put("opacity", m.getAlpha());
                controls.put(touchControlName(m), c);
            }
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("controls", controls);
            try (OutputStream out = new FileOutputStream(f)) {
                out.write(root.toString(2).getBytes("UTF-8"));
            }
            touchLayoutFileLoaded = true;
        } catch (Exception e) {
            Log.w("2S2H", "Could not write touch layout file", e);
        }
    }

    public void setTouchControlsDisabledFromNative(boolean disabled) {
        preferences.edit().putBoolean(PREF_TOUCH_CONTROLS_DISABLED, disabled).apply();
        runOnUiThread(this::applyTouchControlsVisibility);
    }

    public void setTouchFaceButtonLayoutFromNative(int layout) {
        int normalizedLayout = layout >= TOUCH_FACE_BUTTON_LAYOUT_ABXY &&
                layout <= TOUCH_FACE_BUTTON_LAYOUT_GAMECUBE
                ? layout : TOUCH_FACE_BUTTON_LAYOUT_ABXY;
        preferences.edit().putInt(PREF_TOUCH_FACE_BUTTON_LAYOUT, normalizedLayout).apply();
        runOnUiThread(() -> applyTouchFaceButtonLayout(normalizedLayout));
    }

    public void setTouchLeftStickFloatingFromNative(boolean floating) {
        // This build uses a permanently fixed left stick, matching the OoT layout.
        preferences.edit().putBoolean(PREF_TOUCH_LEFT_STICK_FLOATING, false).apply();
        runOnUiThread(this::applyTouchLeftStickMode);
    }

    // Make sure the fixed stick is visible/centered. Position, size and opacity
    // come from the saved editor layout and are NOT overwritten here.
    private void ensureFixedJoystickVisible() {
        if (leftJoystick == null || leftJoystickKnob == null) return;
        leftJoystick.post(() -> {
            leftJoystick.setVisibility(View.VISIBLE);
            leftJoystick.setEnabled(true);
            leftJoystick.setClickable(false);
            leftJoystick.setFocusable(false);
            leftJoystickKnob.setVisibility(View.VISIBLE);
            leftJoystickKnob.setAlpha(1.0f);
            leftJoystickKnob.setScaleX(1.0f);
            leftJoystickKnob.setScaleY(1.0f);
            leftJoystickKnob.setX(leftJoystick.getWidth() / 2.0f - leftJoystickKnob.getWidth() / 2.0f);
            leftJoystickKnob.setY(leftJoystick.getHeight() / 2.0f - leftJoystickKnob.getHeight() / 2.0f);
            leftJoystick.invalidate();
        });
    }

    private void applyTouchLeftStickMode() {
        if (leftJoystick == null) {
            return;
        }
        {
            leftJoystickKnob.setX(leftJoystick.getWidth() / 2.0f - leftJoystickKnob.getWidth() / 2.0f);
            leftJoystickKnob.setY(leftJoystick.getHeight() / 2.0f - leftJoystickKnob.getHeight() / 2.0f);
        }
        leftJoystick.setVisibility(View.VISIBLE);
        leftJoystickKnob.setVisibility(View.VISIBLE);
    }

    private void applyTouchFaceButtonLayout(int layout) {
        if (buttonA == null || buttonB == null || buttonX == null || buttonY == null) {
            return;
        }
        // Face buttons are direct children of button_group (no intermediate container whose
        // bounds would make a dragged button untouchable). Each one is anchored to the
        // bottom-end corner; (left, top) is its position inside the virtual cluster box.
        final int marginEnd = 24, marginBottom = 35;
        if (layout == TOUCH_FACE_BUTTON_LAYOUT_GAMECUBE) {
            // cluster 200x170
            placeFaceButton(buttonA, 70, 85, 80, 200, 170, marginEnd, marginBottom);
            placeFaceButton(buttonB, 46, 30, 104, 200, 170, marginEnd, marginBottom);
            placeFaceButton(buttonX, 46, 154, 37, 200, 170, marginEnd, marginBottom);
            placeFaceButton(buttonY, 46, 77, 15, 200, 170, marginEnd, marginBottom);
        } else if (layout == TOUCH_FACE_BUTTON_LAYOUT_BAYX) {
            placeFaceButton(buttonA, 44, 44, 88, 132, 132, marginEnd, marginBottom);
            placeFaceButton(buttonB, 44, 88, 44, 132, 132, marginEnd, marginBottom);
            placeFaceButton(buttonX, 44, 0, 44, 132, 132, marginEnd, marginBottom);
            placeFaceButton(buttonY, 44, 44, 0, 132, 132, marginEnd, marginBottom);
        } else {
            placeFaceButton(buttonB, 44, 44, 88, 132, 132, marginEnd, marginBottom);
            placeFaceButton(buttonA, 44, 88, 44, 132, 132, marginEnd, marginBottom);
            placeFaceButton(buttonY, 44, 0, 44, 132, 132, marginEnd, marginBottom);
            placeFaceButton(buttonX, 44, 44, 0, 132, 132, marginEnd, marginBottom);
        }
    }

    private void placeFaceButton(Button button, int sizeDp, int leftDp, int topDp,
                                 int clusterWDp, int clusterHDp,
                                 int clusterMarginEndDp, int clusterMarginBottomDp) {
        androidx.constraintlayout.widget.ConstraintLayout.LayoutParams params =
                (androidx.constraintlayout.widget.ConstraintLayout.LayoutParams) button.getLayoutParams();
        params.width = dpToPixels(sizeDp);
        params.height = dpToPixels(sizeDp);
        params.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
        params.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
        int mEnd = dpToPixels(clusterMarginEndDp + clusterWDp - leftDp - sizeDp);
        int mBottom = dpToPixels(clusterMarginBottomDp + clusterHDp - topDp - sizeDp);
        params.setMargins(0, 0, mEnd, mBottom);
        params.setMarginEnd(mEnd);
        button.setLayoutParams(params);
    }

    private void setViewSize(View view, int widthDp, int heightDp) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        params.width = dpToPixels(widthDp);
        params.height = dpToPixels(heightDp);
        view.setLayoutParams(params);
    }

    private int dpToPixels(float dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    // Custom size chosen in the editor, so the press animation never resets it to 1.0.
    private final java.util.WeakHashMap<View, Float> touchBaseScale = new java.util.WeakHashMap<>();

    private float getTouchBaseScale(View view) {
        Float s = touchBaseScale.get(view);
        return s != null ? s : 1.0f;
    }

    private void setTouchControlScale(View view, float scale) {
        view.animate().cancel();
        touchBaseScale.put(view, scale);
        view.setScaleX(scale);
        view.setScaleY(scale);
    }

    private void setTouchButtonPressed(Button button, boolean pressed) {
        button.setPressed(pressed);
        float base = getTouchBaseScale(button);
        float scale = pressed ? base * 0.92f : base;
        button.animate().scaleX(scale).scaleY(scale).setDuration(60).start();
    }

    private void applyTouchControlsVisibility() {
        if (overlayView == null) {
            return;
        }

        boolean touchControlsDisabled = preferences.getBoolean(PREF_TOUCH_CONTROLS_DISABLED, false);
        overlayView.setVisibility(touchControlsDisabled ? View.GONE : View.VISIBLE);

        if (buttonGroup != null) {
            boolean controlsHidden = preferences.getBoolean(PREF_TOUCH_CONTROLS_HIDDEN, false);
            buttonGroup.setVisibility(controlsHidden ? View.INVISIBLE : View.VISIBLE);
        }
    }

    private void setupToggleButton(Button button, ViewGroup uiGroup){
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean controlsHidden = uiGroup.getVisibility() == View.VISIBLE;
                preferences.edit().putBoolean(PREF_TOUCH_CONTROLS_HIDDEN, controlsHidden).apply();
                applyTouchControlsVisibility();
            }
        });
    }

    // ===== Botones con deslizamiento (igual que Mupen64Plus-AE) =====
    // Cada dedo se prueba contra TODOS los botones en cada movimiento, sin importar dónde empezó.
    private final Map<Integer, View> slidingActiveButtons = new HashMap<>();
    private final Map<View, Integer> slidingButtonPressCounts = new HashMap<>();
    // Dedos que empezaron sobre un botón. Siguen siendo del botón aunque pasen por un hueco.
    private final Set<Integer> slidingOwnedPointers = new HashSet<>();

    // Tiempo mínimo que un botón se mantiene pulsado hacia el juego. El juego lee el control
    // ~20 veces por segundo; un toque más corto que eso puede perderse y no equipar el objeto.
    private static final long MIN_BUTTON_HOLD_MS = 90;
    private final Handler touchHandler = new Handler(Looper.getMainLooper());
    private final Map<Integer, Long> sdlButtonDownTime = new HashMap<>();
    private final Map<Integer, Runnable> sdlPendingRelease = new HashMap<>();

    private void sdlButtonDown(int button) {
        Runnable pending = sdlPendingRelease.remove(button);
        if (pending != null) touchHandler.removeCallbacks(pending);
        sdlButtonDownTime.put(button, SystemClock.uptimeMillis());
        setButton(button, true);
    }

    private void sdlButtonUp(int button) {
        Long t = sdlButtonDownTime.get(button);
        long elapsed = t == null ? MIN_BUTTON_HOLD_MS : SystemClock.uptimeMillis() - t;
        if (elapsed >= MIN_BUTTON_HOLD_MS) {
            sdlButtonDownTime.remove(button);
            setButton(button, false);
            return;
        }
        if (sdlPendingRelease.containsKey(button)) return;
        Runnable r = () -> {
            sdlPendingRelease.remove(button);
            sdlButtonDownTime.remove(button);
            setButton(button, false);
        };
        sdlPendingRelease.put(button, r);
        touchHandler.postDelayed(r, MIN_BUTTON_HOLD_MS - elapsed);
    }

    private float rawPointerX(MotionEvent e, int i, View v) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return e.getRawX(i);
        return e.getRawX() + (e.getX(i) - e.getX(0)) * v.getScaleX();
    }

    private float rawPointerY(MotionEvent e, int i, View v) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return e.getRawY(i);
        return e.getRawY() + (e.getY(i) - e.getY(0)) * v.getScaleY();
    }

    // Dedos que caen en zonas vacías o en la cámara también activan los botones al pasar encima.
    private void routeEmptyAreaTouch(View source, MotionEvent event, int skipPointerId) {
        if (controlEditMode) return;
        int action = event.getActionMasked();
        int ai = event.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int id = event.getPointerId(ai);
                if (id != skipPointerId) updateSlidingPointer(id, rawPointerX(event, ai, source), rawPointerY(event, ai, source));
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < event.getPointerCount(); i++) {
                    int id = event.getPointerId(i);
                    if (id == skipPointerId || slidingOwnedPointers.contains(id)) continue;
                    updateSlidingPointer(id, rawPointerX(event, i, source), rawPointerY(event, i, source));
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                releaseSlidingPointer(event.getPointerId(ai));
                break;
            case MotionEvent.ACTION_CANCEL:
                for (int i = 0; i < event.getPointerCount(); i++) releaseSlidingPointer(event.getPointerId(i));
                break;
        }
    }

    private boolean handleSlidingButtonTouch(View source, MotionEvent event) {
        // Evita que un ancestro robe el flujo de toques de este control.
        if (source.getParent() instanceof ViewGroup) {
            ((ViewGroup) source.getParent()).requestDisallowInterceptTouchEvent(true);
        }
        int action = event.getActionMasked();
        int actionIndex = event.getActionIndex();

        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            int pointerId = event.getPointerId(actionIndex);
            slidingOwnedPointers.add(pointerId);
            updateSlidingPointer(pointerId, rawPointerX(event, actionIndex, source), rawPointerY(event, actionIndex, source));
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            for (int i = 0; i < event.getPointerCount(); i++) {
                int pointerId = event.getPointerId(i);
                if (!slidingOwnedPointers.contains(pointerId)) continue;
                updateSlidingPointer(pointerId, rawPointerX(event, i, source), rawPointerY(event, i, source));
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            slidingOwnedPointers.remove(event.getPointerId(actionIndex));
            releaseSlidingPointer(event.getPointerId(actionIndex));
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            for (int i = 0; i < event.getPointerCount(); i++) {
                slidingOwnedPointers.remove(event.getPointerId(i));
                releaseSlidingPointer(event.getPointerId(i));
            }
            return true;
        }
        return true;
    }

    private void updateSlidingPointer(int pointerId, float rawX, float rawY) {
        View target = findSlidingButtonAt(rawX, rawY);
        View previous = slidingActiveButtons.get(pointerId);
        if (target == previous) return;
        if (previous != null) releaseSlidingButtonForPointer(previous);
        if (target == null) slidingActiveButtons.remove(pointerId);
        else {
            slidingActiveButtons.put(pointerId, target);
            pressSlidingButtonForPointer(target);
        }
    }

    private void releaseSlidingPointer(int pointerId) {
        View previous = slidingActiveButtons.remove(pointerId);
        if (previous != null) releaseSlidingButtonForPointer(previous);
    }

    private void pressSlidingButtonForPointer(View button) {
        int count = slidingButtonPressCounts.containsKey(button) ? slidingButtonPressCounts.get(button) : 0;
        slidingButtonPressCounts.put(button, count + 1);
        if (count == 0) pressSlidingButton(button);
    }

    private void releaseSlidingButtonForPointer(View button) {
        Integer count = slidingButtonPressCounts.get(button);
        if (count == null) return;
        if (count <= 1) {
            slidingButtonPressCounts.remove(button);
            releaseSlidingButton(button);
        } else {
            slidingButtonPressCounts.put(button, count - 1);
        }
    }

    private View findSlidingButtonAt(float rawX, float rawY) {
        int[] ids = { R.id.buttonA, R.id.buttonB, R.id.buttonX, R.id.buttonY,
                R.id.buttonLB, R.id.buttonRB, R.id.buttonZL, R.id.buttonZR, R.id.buttonStart, R.id.buttonBack,
                R.id.buttonDpadUp, R.id.buttonDpadDown, R.id.buttonDpadLeft, R.id.buttonDpadRight,
                R.id.buttonCRightUp, R.id.buttonCRightDown, R.id.buttonCRightLeft, R.id.buttonCRightRight };
        if (buttonGroup != null && buttonGroup.getVisibility() != View.VISIBLE) return null;
        for (int i = ids.length - 1; i >= 0; i--) {
            View candidate = overlayView.findViewById(ids[i]);
            if (candidate == null || candidate.getVisibility() != View.VISIBLE || candidate.getAlpha() <= 0.01f) continue;
            Rect bounds = new Rect();
            if (candidate.getGlobalVisibleRect(bounds) && bounds.contains((int) rawX, (int) rawY)) return candidate;
        }
        return null;
    }

    // Botón/eje SDL que corresponde a cada control. -100 = sin botón SDL.
    private int sdlButtonFor(int id) {
        if (id == R.id.buttonA) return ControllerButtons.BUTTON_A;
        if (id == R.id.buttonB) return ControllerButtons.BUTTON_B;
        if (id == R.id.buttonX) return ControllerButtons.BUTTON_X;
        if (id == R.id.buttonY) return ControllerButtons.BUTTON_Y;
        if (id == R.id.buttonLB) return ControllerButtons.BUTTON_LB;
        if (id == R.id.buttonRB) return ControllerButtons.BUTTON_RB;
        if (id == R.id.buttonZL) return ControllerButtons.AXIS_LT;
        if (id == R.id.buttonZR) return ControllerButtons.AXIS_RT;
        if (id == R.id.buttonStart) return ControllerButtons.BUTTON_START;
        if (id == R.id.buttonDpadUp) return ControllerButtons.BUTTON_DPAD_UP;
        if (id == R.id.buttonDpadDown) return ControllerButtons.BUTTON_DPAD_DOWN;
        if (id == R.id.buttonDpadLeft) return ControllerButtons.BUTTON_DPAD_LEFT;
        if (id == R.id.buttonDpadRight) return ControllerButtons.BUTTON_DPAD_RIGHT;
        return -100;
    }

    private void setSlidingVisualPressed(View v, boolean pressed) {
        if (v instanceof Button) setTouchButtonPressed((Button) v, pressed);
        else v.setPressed(pressed);
    }

    private void pressSlidingButton(View v) {
        if (v == null) return;
        int id = v.getId();
        setSlidingVisualPressed(v, true);
        int b = sdlButtonFor(id);
        if (b != -100) sdlButtonDown(b);
        else if (id == R.id.buttonBack) nativeGamepadBackPressed();
        else if (id == R.id.buttonCRightUp) setAxis(ControllerButtons.AXIS_RY, (short) -Short.MAX_VALUE);
        else if (id == R.id.buttonCRightDown) setAxis(ControllerButtons.AXIS_RY, (short) Short.MAX_VALUE);
        else if (id == R.id.buttonCRightLeft) setAxis(ControllerButtons.AXIS_RX, (short) -Short.MAX_VALUE);
        else if (id == R.id.buttonCRightRight) setAxis(ControllerButtons.AXIS_RX, (short) Short.MAX_VALUE);
    }

    private void releaseSlidingButton(View v) {
        if (v == null) return;
        int id = v.getId();
        setSlidingVisualPressed(v, false);
        int b = sdlButtonFor(id);
        if (b != -100) sdlButtonUp(b);
        else if (id == R.id.buttonCRightUp || id == R.id.buttonCRightDown) setAxis(ControllerButtons.AXIS_RY, (short) 0);
        else if (id == R.id.buttonCRightLeft || id == R.id.buttonCRightRight) setAxis(ControllerButtons.AXIS_RX, (short) 0);
    }

    // Instala (o reinstala, al salir del editor) el mismo gestor de deslizamiento en todos los botones.
    private void installButtonTouchListeners() {
        int[] ids = { R.id.buttonA, R.id.buttonB, R.id.buttonX, R.id.buttonY,
                R.id.buttonLB, R.id.buttonRB, R.id.buttonZL, R.id.buttonZR, R.id.buttonStart, R.id.buttonBack,
                R.id.buttonDpadUp, R.id.buttonDpadDown, R.id.buttonDpadLeft, R.id.buttonDpadRight,
                R.id.buttonCRightUp, R.id.buttonCRightDown, R.id.buttonCRightLeft, R.id.buttonCRightRight };
        for (int id : ids) {
            View v = overlayView.findViewById(id);
            if (v != null) v.setOnTouchListener((view, event) -> handleSlidingButtonTouch(view, event));
        }
        if (buttonToggle != null) {
            buttonToggle.setOnTouchListener(null);
            buttonToggle.setPressed(false);
        }
    }

    boolean TouchAreaEnabled = true;

    void DisableTouchArea(){
        TouchAreaEnabled = false;
    }
    void EnableTouchArea(){
        TouchAreaEnabled = true;
    }

    private boolean isTouchInsideFixedJoystick(MotionEvent event, int pointerIndex) {
        if (leftJoystick == null || leftJoystick.getVisibility() != View.VISIBLE) return false;
        int[] location = new int[2];
        leftJoystick.getLocationOnScreen(location); // already top-left of the scaled view
        float x = event.getRawX() + (event.getX(pointerIndex) - event.getX());
        float y = event.getRawY() + (event.getY(pointerIndex) - event.getY());
        float w = leftJoystick.getWidth() * leftJoystick.getScaleX();
        float h = leftJoystick.getHeight() * leftJoystick.getScaleY();
        return x >= location[0] && x <= location[0] + w
                && y >= location[1] && y <= location[1] + h;
    }

    // Zona izquierda vacía: ya NO mueve el stick. El stick es fijo (como en Ocarina) y se controla
    // sólo tocando el propio stick. Esta zona únicamente permite deslizar el dedo sobre los botones.
    private void setupFloatingJoystick(FrameLayout touchArea) {
        leftJoystick.post(() -> applyTouchLeftStickMode());
        // La zona va al fondo para que el stick y los botones reciban los toques primero.
        ViewGroup parent = (ViewGroup) touchArea.getParent();
        if (parent != null) {
            parent.removeView(touchArea);
            parent.addView(touchArea, 0);
        }
        touchArea.setOnTouchListener((view, event) -> {
            routeEmptyAreaTouch(view, event, -1);
            return true;
        });
    }

    private void updateLeftJoystickFromTouch(float touchX, float touchY, float maxRadius) {
        // maxRadius is in unscaled px; the stick may be resized in the editor.
        float s = Math.max(0.1f, leftJoystick.getScaleX());
        float radius = maxRadius * s;
        float deltaX = touchX - leftStickStartX;
        float deltaY = touchY - leftStickStartY;
        float distance = (float) Math.sqrt(deltaX * deltaX + deltaY * deltaY);
        if (distance > radius && distance > 0.0f) {
            float k = radius / distance;
            deltaX *= k;
            deltaY *= k;
        }
        leftJoystickKnob.setX(leftJoystick.getWidth() / 2.0f + deltaX / s - leftJoystickKnob.getWidth() / 2.0f);
        leftJoystickKnob.setY(leftJoystick.getHeight() / 2.0f + deltaY / s - leftJoystickKnob.getHeight() / 2.0f);
        setAxis(ControllerButtons.AXIS_LX, (short) (deltaX / radius * Short.MAX_VALUE));
        setAxis(ControllerButtons.AXIS_LY, (short) (deltaY / radius * Short.MAX_VALUE));
    }

    private void setupTouchAreas(FrameLayout touchArea) {
        final float leftMaxRadius = dpToPixels(51);
        leftJoystick.setVisibility(View.INVISIBLE);
        touchArea.setOnTouchListener((view, event) -> {
            if (!TouchAreaEnabled) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN:
                    return startTouchAreaPointer(view, event, event.getActionIndex());
                case MotionEvent.ACTION_MOVE:
                    updateTouchAreaPointers(event, leftMaxRadius);
                    return leftStickPointerId != MotionEvent.INVALID_POINTER_ID ||
                            rightStickPointerId != MotionEvent.INVALID_POINTER_ID;
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_UP:
                    releaseTouchAreaPointer(event.getPointerId(event.getActionIndex()));
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    resetLeftStick();
                    resetRightTouch();
                    return true;
                default:
                    return true;
            }
        });
    }

    private boolean startTouchAreaPointer(View view, MotionEvent event, int pointerIndex) {
        float x = event.getX(pointerIndex);
        float y = event.getY(pointerIndex);
        int pointerId = event.getPointerId(pointerIndex);
        if (x < view.getWidth() * 0.46f && leftStickPointerId == MotionEvent.INVALID_POINTER_ID) {
            leftStickPointerId = pointerId;
            leftStickStartX = x;
            leftStickStartY = y;
            leftJoystick.setX(x - leftJoystick.getWidth() / 2.0f);
            leftJoystick.setY(y - leftJoystick.getHeight() / 2.0f);
            leftJoystickKnob.setX(leftJoystick.getWidth() / 2.0f - leftJoystickKnob.getWidth() / 2.0f);
            leftJoystickKnob.setY(leftJoystick.getHeight() / 2.0f - leftJoystickKnob.getHeight() / 2.0f);
            leftJoystick.setVisibility(View.VISIBLE);
            return true;
        }
        if (x > view.getWidth() * 0.52f && rightStickPointerId == MotionEvent.INVALID_POINTER_ID) {
            rightStickPointerId = pointerId;
            rightStickStartX = x;
            rightStickStartY = y;
            return true;
        }
        return false;
    }

    private void updateTouchAreaPointers(MotionEvent event, float leftMaxRadius) {
        int leftIndex = event.findPointerIndex(leftStickPointerId);
        if (leftIndex >= 0) {
            float deltaX = event.getX(leftIndex) - leftStickStartX;
            float deltaY = event.getY(leftIndex) - leftStickStartY;
            float distance = (float) Math.sqrt(deltaX * deltaX + deltaY * deltaY);
            if (distance > leftMaxRadius && distance > 0.0f) {
                float scale = leftMaxRadius / distance;
                deltaX *= scale;
                deltaY *= scale;
            }
            leftJoystickKnob.setX(leftJoystick.getWidth() / 2.0f + deltaX -
                    leftJoystickKnob.getWidth() / 2.0f);
            leftJoystickKnob.setY(leftJoystick.getHeight() / 2.0f + deltaY -
                    leftJoystickKnob.getHeight() / 2.0f);
            setAxis(ControllerButtons.AXIS_LX, (short) (deltaX / leftMaxRadius * Short.MAX_VALUE));
            setAxis(ControllerButtons.AXIS_LY, (short) (deltaY / leftMaxRadius * Short.MAX_VALUE));
        }

        int rightIndex = event.findPointerIndex(rightStickPointerId);
        if (rightIndex >= 0) {
            setCameraState(0, clampTouchCamera(
                    (event.getX(rightIndex) - rightStickStartX) * 15.0f));
            setCameraState(1, clampTouchCamera(
                    (event.getY(rightIndex) - rightStickStartY) * 15.0f));
        }
    }

    private void releaseTouchAreaPointer(int pointerId) {
        if (pointerId == leftStickPointerId) {
            resetLeftStick();
        }
        if (pointerId == rightStickPointerId) {
            resetRightTouch();
        }
    }

    private void resetLeftStick() {
        leftStickPointerId = MotionEvent.INVALID_POINTER_ID;
        setAxis(ControllerButtons.AXIS_LX, (short) 0);
        setAxis(ControllerButtons.AXIS_LY, (short) 0);
        leftJoystick.setVisibility(View.INVISIBLE);
    }

    private void resetRightTouch() {
        rightStickPointerId = MotionEvent.INVALID_POINTER_ID;
        setAxis(ControllerButtons.AXIS_RX, (short) 0);
        setAxis(ControllerButtons.AXIS_RY, (short) 0);
    }

    private void setupLookAround(FrameLayout rightScreenArea) {
        rightScreenArea.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (!TouchAreaEnabled) {
                    return false;
                }

                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                    case MotionEvent.ACTION_POINTER_DOWN: {
                        if (rightStickPointerId == MotionEvent.INVALID_POINTER_ID) {
                            int pointerIndex = event.getActionIndex();
                            rightStickPointerId = event.getPointerId(pointerIndex);
                            rightStickStartX = event.getX(pointerIndex);
                            rightStickStartY = event.getY(pointerIndex);
                        }
                        break;
                    }

                    case MotionEvent.ACTION_MOVE: {
                        int pointerIndex = event.findPointerIndex(rightStickPointerId);
                        if (pointerIndex >= 0) {
                            // Si el dedo de la cámara está sobre un botón, el botón manda y la cámara
                            // se detiene; al salir del botón la cámara retoma desde ese punto.
                            if (slidingActiveButtons.containsKey(rightStickPointerId)) {
                                setAxis(ControllerButtons.AXIS_RX, (short) 0);
                                setAxis(ControllerButtons.AXIS_RY, (short) 0);
                                rightStickStartX = event.getX(pointerIndex);
                                rightStickStartY = event.getY(pointerIndex);
                                break;
                            }
                            // Displacement from the initial contact behaves like a
                            // physical stick held away from centre until released.
                            float deltaX = event.getX(pointerIndex) - rightStickStartX;
                            float deltaY = event.getY(pointerIndex) - rightStickStartY;
                            float maxRadius = dpToPixels(51);
                            float distance = (float) Math.sqrt(deltaX * deltaX + deltaY * deltaY);
                            if (distance > maxRadius && distance > 0.0f) {
                                float scale = maxRadius / distance;
                                deltaX *= scale;
                                deltaY *= scale;
                            }

                            // Feed the virtual controller's real right-stick axes.
                            setAxis(ControllerButtons.AXIS_RX,
                                    (short) (deltaX / maxRadius * Short.MAX_VALUE));
                            setAxis(ControllerButtons.AXIS_RY,
                                    (short) (deltaY / maxRadius * Short.MAX_VALUE));
                        }
                        break;
                    }

                    case MotionEvent.ACTION_POINTER_UP:
                    case MotionEvent.ACTION_UP:
                        if (event.getPointerId(event.getActionIndex()) == rightStickPointerId) {
                            resetRightTouch();
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        resetRightTouch();
                        break;
                    default:
                        break;
                }

                // Igual que Mupen64Plus-AE: cada dedo se prueba contra todos los botones.
                routeEmptyAreaTouch(v, event, -1);
                return true;
            }
        });
    }

    private static float clampTouchCamera(float value) {
        // 2Ship multiplies this value by 10, matching the physical N64
        // right stick's approximate -85..85 range.
        return Math.max(-85.0f, Math.min(85.0f, value));
    }





    // Stick fijo (igual que Ocarina of Time): al tocar cualquier punto del stick, Link va directamente
    // hacia esa posición sin tener que empezar en el centro; al soltar vuelve al centro.
    private void setupJoystick(FrameLayout joystickLayout, ImageView joystickKnob, boolean isLeft) {
        joystickLayout.post(() -> {
            final float joystickCenterX = joystickLayout.getWidth() / 2f;
            final float joystickCenterY = joystickLayout.getHeight() / 2f;

            joystickLayout.setOnTouchListener(new View.OnTouchListener() {
                private int activePointerId = MotionEvent.INVALID_POINTER_ID;

                private void resetJoystick() {
                    joystickKnob.setX(joystickCenterX - joystickKnob.getWidth() / 2f);
                    joystickKnob.setY(joystickCenterY - joystickKnob.getHeight() / 2f);
                    setAxis(isLeft ? ControllerButtons.AXIS_LX : ControllerButtons.AXIS_RX, (short) 0);
                    setAxis(isLeft ? ControllerButtons.AXIS_LY : ControllerButtons.AXIS_RY, (short) 0);
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                }

                private void updateJoystick(MotionEvent event, int pointerIndex) {
                    float deltaX = event.getX(pointerIndex) - joystickCenterX;
                    float deltaY = event.getY(pointerIndex) - joystickCenterY;
                    float maxRadius = Math.max(1f, joystickLayout.getWidth() / 2f - joystickKnob.getWidth() / 2f);
                    float distance = (float) Math.sqrt(deltaX * deltaX + deltaY * deltaY);
                    if (distance > maxRadius) {
                        float scale = maxRadius / distance;
                        deltaX *= scale;
                        deltaY *= scale;
                    }
                    joystickKnob.setX(joystickCenterX + deltaX - joystickKnob.getWidth() / 2f);
                    joystickKnob.setY(joystickCenterY + deltaY - joystickKnob.getHeight() / 2f);
                    setAxis(isLeft ? ControllerButtons.AXIS_LX : ControllerButtons.AXIS_RX,
                            (short) (deltaX / maxRadius * Short.MAX_VALUE));
                    setAxis(isLeft ? ControllerButtons.AXIS_LY : ControllerButtons.AXIS_RY,
                            (short) (deltaY / maxRadius * Short.MAX_VALUE));
                }

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    // Mantiene el flujo del dedo del stick independiente de los botones.
                    if (v.getParent() instanceof ViewGroup) {
                        ((ViewGroup) v.getParent()).requestDisallowInterceptTouchEvent(true);
                    }
                    int action = event.getActionMasked();
                    int index = event.getActionIndex();
                    if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = event.getPointerId(index);
                            updateJoystick(event, index);
                        }
                    } else if (action == MotionEvent.ACTION_MOVE) {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            int pointerIndex = event.findPointerIndex(activePointerId);
                            if (pointerIndex >= 0) updateJoystick(event, pointerIndex);
                        }
                    } else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
                        if (event.getPointerId(index) == activePointerId) resetJoystick();
                    } else if (action == MotionEvent.ACTION_CANCEL) {
                        resetJoystick();
                    }
                    return true;
                }
            });
        });
    }

    }
