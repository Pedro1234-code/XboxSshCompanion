package dev.xboxcompanion.ssh;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.InetAddresses;
import android.os.Bundle;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.UserInfo;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final String USER = "DevToolsUser";
    private static final int SSH_PORT = 22;
    private static final String[] LOOPBACK_PACKAGES = {
            "Microsoft.MicrosoftEdge.CoreShell_8wekyb3d8bbwe",
            "Microsoft.MicrosoftEdge.Gecko_8wekyb3d8bbwe",
            "Megler_7p434m16tbgc6",
            "Microsoft.MicrosoftEdge.Megler_8wekyb3d8bbwe"
    };
    private static final long COMMAND_TIMEOUT_MS = 30000;
    private static final OutputStream DISCARD_OUTPUT = new OutputStream() {
        @Override public void write(int value) { }
        @Override public void write(byte[] data, int offset, int length) { }
    };
    private LinearLayout layout;
    private EditText address;
    private Button connection;
    private Button enableInstallation;
    private TextView status;
    private Session session;
    private Thread worker;
    private boolean enablingInstallation;
    private AlertDialog trustDialog;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        final int padding = (int) (24 * getResources().getDisplayMetrics().density);
        layout.setPadding(padding, padding, padding, padding);
        scroll.addView(layout);
        setContentView(scroll);

        label(getString(R.string.app_name)).setTextSize(28);
        label(getString(R.string.account, USER));
        address = field(R.string.address, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (state != null) {
            address.setText(state.getString("address"));
        }
        connection = button(R.string.connect, view -> connectOrDisconnect());
        status = label(getString(R.string.disconnected));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        enableInstallation = button(R.string.enable_installation, view -> enableInstallation());
        enableInstallation.setEnabled(false);
        button(R.string.instructions, view -> showLanguages());
        View spacer = new View(this);
        layout.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1));
        label(getString(R.string.credit)).setGravity(android.view.Gravity.CENTER_HORIZONTAL);
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(16);
        layout.addView(view);
        return view;
    }

    private EditText field(int title, int type) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint(title);
        field.setInputType(type);
        layout.addView(field);
        return field;
    }

    private Button button(int text, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(listener);
        layout.addView(button);
        return button;
    }

    private void showLanguages() {
        final String[] tags = {"pt-BR", "en", "es"};
        new AlertDialog.Builder(this).setTitle(R.string.instructions)
                .setItems(new String[]{"Português", "English", "Español"}, (dialog, index) -> {
                    Configuration config = new Configuration(getResources().getConfiguration());
                    config.setLocale(Locale.forLanguageTag(tags[index]));
                    Context localized = createConfigurationContext(config);
                    new AlertDialog.Builder(localized)
                            .setTitle(localized.getString(R.string.instructions))
                            .setMessage(localized.getString(R.string.help))
                            .setPositiveButton(android.R.string.ok, null).show();
                }).show();
    }

    private void connectOrDisconnect() {
        if (session != null) {
            closeSession();
            showResult(R.string.disconnected);
            return;
        }
        String host = parseAddress(address.getText().toString());
        if (host == null) {
            showInputError(address, R.string.invalid_ip);
            return;
        }
        address.setError(null);
        address.setText(host);
        status.setText(R.string.disconnected);

        EditText password = new EditText(this);
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        AlertDialog prompt = new AlertDialog.Builder(this)
                .setTitle(R.string.password).setMessage(R.string.password_hint).setView(password)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.connect, (dialog, which) -> startConnection(
                        host, password.getText().toString().getBytes(StandardCharsets.UTF_8)))
                .create();
        prompt.setOnDismissListener(dialog -> password.getText().clear());
        prompt.show();
    }

    private static String parseAddress(String input) {
        String host = NumericAddress.hostFrom(input);
        if (host == null || host.indexOf(':') < 0) return host;
        return InetAddresses.isNumericAddress(host) ? host : null;
    }

    private void showInputError(EditText field, int message) {
        status.setText(message);
        field.requestFocus();
        field.setError(getString(message));
    }

    private void startConnection(String host, byte[] password) {
        connection.setEnabled(false);
        address.setEnabled(false);
        status.setText(R.string.connecting);
        worker = new Thread(() -> {
            Session candidate = null;
            int result;
            PinnedKey pin = new PinnedKey("[" + host + "]:" + SSH_PORT);
            try {
                JSch client = new JSch();
                client.setHostKeyRepository(pin);
                candidate = client.getSession(USER, host, SSH_PORT);
                candidate.setConfig("StrictHostKeyChecking", "yes");
                candidate.setConfig("PreferredAuthentications", "password,keyboard-interactive");
                candidate.setPassword(password);
                candidate.connect(15000);
                candidate.setServerAliveInterval(15000);
                result = R.string.connected;
            } catch (Exception failure) {
                if (candidate != null) candidate.disconnect();
                candidate = null;
                result = pin.failure;
            } finally {
                Arrays.fill(password, (byte) 0);
            }
            Session connected = candidate;
            int message = result;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) {
                    if (connected != null) new Thread(connected::disconnect, "SSH close").start();
                    return;
                }
                worker = null;
                session = connected;
                showResult(message);
                if (connected != null) watchConnection(connected);
            });
        }, "SSH connect");
        worker.start();
    }

    private void watchConnection(Session connected) {
        status.postDelayed(() -> {
            if (session != connected) return;
            if (connected.isConnected()) {
                watchConnection(connected);
            } else {
                session = null;
                showResult(R.string.connection_closed);
            }
        }, 1000);
    }

    private void enableInstallation() {
        Session connected = session;
        if (connected == null || !connected.isConnected() || enablingInstallation) return;
        enablingInstallation = true;
        connection.setEnabled(false);
        enableInstallation.setEnabled(false);
        status.setText(R.string.enabling_installation);

        new Thread(() -> {
            StringBuilder failures = new StringBuilder();
            for (String packageName : LOOPBACK_PACKAGES) {
                String failureMessage;
                try {
                    int exitCode = addLoopbackExemption(connected, packageName);
                    if (exitCode == 0) continue;
                    failureMessage = exitCode < 0
                            ? getString(R.string.installation_unconfirmed, packageName)
                            : getString(R.string.installation_failed, packageName, exitCode);
                } catch (Exception failure) {
                    failureMessage = getString(R.string.installation_unconfirmed, packageName);
                }
                if (failures.length() > 0) failures.append('\n');
                failures.append(failureMessage);
            }
            String result = failures.length() == 0
                    ? getString(R.string.installation_enabled)
                    : failures.toString();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                enablingInstallation = false;
                if (session == connected && !connected.isConnected()) session = null;
                showResult(R.string.disconnected);
                status.setText(result);
            });
        }, "Xbox loopback exemptions").start();
    }

    private int addLoopbackExemption(Session connected, String packageName) throws Exception {
        ChannelExec channel = (ChannelExec) connected.openChannel("exec");
        try {
            channel.setCommand("CheckNetIsolation.exe LoopbackExempt -a -n=\"" + packageName + "\"");
            channel.setInputStream(null);
            channel.setOutputStream(DISCARD_OUTPUT, true);
            channel.setErrStream(DISCARD_OUTPUT, true);
            channel.connect(10000);
            long deadline = android.os.SystemClock.elapsedRealtime() + COMMAND_TIMEOUT_MS;
            while (!channel.isClosed() && connected.isConnected()
                    && android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(100);
            }
            return channel.isClosed() ? channel.getExitStatus() : -1;
        } finally {
            channel.disconnect();
        }
    }

    private void showResult(int message) {
        connection.setEnabled(!enablingInstallation);
        enableInstallation.setEnabled(session != null && !enablingInstallation);
        connection.setText(session == null ? R.string.connect : R.string.disconnect);
        address.setEnabled(session == null);
        status.setText(message);
    }

    private void closeSession() {
        Session previous = session;
        session = null;
        if (previous != null) new Thread(previous::disconnect, "SSH close").start();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("address", address.getText().toString());
    }

    @Override
    protected void onDestroy() {
        if (worker != null) worker.interrupt();
        if (trustDialog != null) trustDialog.dismiss();
        closeSession();
        super.onDestroy();
    }

    private final class PinnedKey implements HostKeyRepository {
        private final String endpoint;
        private int failure = R.string.failure;

        PinnedKey(String endpoint) {
            this.endpoint = endpoint;
        }

        @Override
        public int check(String host, byte[] key) {
            String fingerprint;
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
                fingerprint = "SHA256:" + Base64.encodeToString(digest, Base64.NO_WRAP | Base64.NO_PADDING);
            } catch (NoSuchAlgorithmException unavailable) {
                throw new IllegalStateException(unavailable);
            }
            SharedPreferences pins = getSharedPreferences("host_keys", MODE_PRIVATE);
            String saved = pins.getString(endpoint, null);
            if (fingerprint.equals(saved)) return OK;
            String prompt = saved == null
                    ? getString(R.string.confirm, endpoint, fingerprint)
                    : getString(R.string.confirm_changed, endpoint, saved, fingerprint);
            if (confirm(prompt)) {
                return pins.edit().putString(endpoint, fingerprint).commit() ? OK : NOT_INCLUDED;
            }
            failure = R.string.declined;
            return NOT_INCLUDED;
        }

        private boolean confirm(String prompt) {
            CountDownLatch dismissed = new CountDownLatch(1);
            AtomicBoolean trusted = new AtomicBoolean();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) {
                    dismissed.countDown();
                    return;
                }
                trustDialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle(R.string.host_key)
                        .setMessage(prompt)
                        .setPositiveButton(R.string.trust, (dialog, which) -> trusted.set(true))
                        .setNegativeButton(android.R.string.cancel, null).create();
                trustDialog.setOnDismissListener(dialog -> {
                    trustDialog = null;
                    dismissed.countDown();
                });
                trustDialog.show();
            });
            try {
                dismissed.await();
                return trusted.get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override public String getKnownHostsRepositoryID() { return "host_keys"; }
        @Override public HostKey[] getHostKey() { return new HostKey[0]; }
        @Override public HostKey[] getHostKey(String host, String type) { return getHostKey(); }
        @Override public void add(HostKey key, UserInfo user) { }
        @Override public void remove(String host, String type) { }
        @Override public void remove(String host, String type, byte[] key) { }
    }
}
