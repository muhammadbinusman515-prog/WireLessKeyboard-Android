package com.wirelesskeyboard.androidapp;

import android.os.Bundle;
import android.text.Editable;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.textfield.TextInputEditText;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * WirelessKeyboard Android client.
 *
 * Connects to the Windows server over a TCP socket and sends whatever text the
 * user types. Also supports special keys (Enter, Backspace, Tab, arrows) via
 * marker sequences like {ENTER}, {BACKSPACE}, etc.
 *
 * All network work runs on a background thread; UI updates are posted back to
 * the main thread via runOnUiThread.
 */
public class MainActivity extends AppCompatActivity {

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;

    // Special key markers — must match the server's MARKER_RE pattern.
    private static final String KEY_ENTER = "{ENTER}";
    private static final String KEY_BACKSPACE = "{BACKSPACE}";
    private static final String KEY_TAB = "{TAB}";
    private static final String KEY_UP = "{UP}";
    private static final String KEY_DOWN = "{DOWN}";
    private static final String KEY_LEFT = "{LEFT}";
    private static final String KEY_RIGHT = "{RIGHT}";

    private TextInputEditText hostEditText;
    private TextInputEditText portEditText;
    private TextInputEditText textEditText;
    private CheckBox sendWithEnterCheckBox;
    private Button connectButton;
    private Button sendButton;
    private Button enterButton;
    private Button backspaceButton;
    private Button tabButton;
    private Button upButton;
    private Button downButton;
    private Button leftButton;
    private Button rightButton;
    private TextView statusTextView;

    private final ExecutorService networkExecutor = Executors.newSingleThreadExecutor();

    // Touched only from the network thread.
    private Socket socket;
    private OutputStream out;
    private InputStream in;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        hostEditText = findViewById(R.id.hostEditText);
        portEditText = findViewById(R.id.portEditText);
        textEditText = findViewById(R.id.textEditText);
        sendWithEnterCheckBox = findViewById(R.id.sendWithEnterCheckBox);
        connectButton = findViewById(R.id.connectButton);
        sendButton = findViewById(R.id.sendButton);
        enterButton = findViewById(R.id.enterButton);
        backspaceButton = findViewById(R.id.backspaceButton);
        tabButton = findViewById(R.id.tabButton);
        upButton = findViewById(R.id.upButton);
        downButton = findViewById(R.id.downButton);
        leftButton = findViewById(R.id.leftButton);
        rightButton = findViewById(R.id.rightButton);
        statusTextView = findViewById(R.id.statusTextView);

        connectButton.setOnClickListener(v -> {
            if (isConnected()) {
                disconnect();
            } else {
                connect();
            }
        });

        sendButton.setOnClickListener(v -> sendText());
        enterButton.setOnClickListener(v -> sendSpecialKey(KEY_ENTER));
        backspaceButton.setOnClickListener(v -> sendSpecialKey(KEY_BACKSPACE));
        tabButton.setOnClickListener(v -> sendSpecialKey(KEY_TAB));
        upButton.setOnClickListener(v -> sendSpecialKey(KEY_UP));
        downButton.setOnClickListener(v -> sendSpecialKey(KEY_DOWN));
        leftButton.setOnClickListener(v -> sendSpecialKey(KEY_LEFT));
        rightButton.setOnClickListener(v -> sendSpecialKey(KEY_RIGHT));
    }

    private boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    private void connect() {
        String host = textOf(hostEditText).trim();
        String portStr = textOf(portEditText).trim();

        if (host.isEmpty()) {
            setStatus(getString(R.string.status_err_host));
            return;
        }
        final int port;
        try {
            port = Integer.parseInt(portStr);
        } catch (NumberFormatException e) {
            setStatus(getString(R.string.status_err_port));
            return;
        }

        setStatus(getString(R.string.status_connecting, host, port));
        setConnectionInputsEnabled(false);

        networkExecutor.execute(() -> {
            try {
                Socket s = new Socket();
                s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                s.setSoTimeout(READ_TIMEOUT_MS);
                out = s.getOutputStream();
                in = s.getInputStream();
                socket = s;
                runOnUiThread(() -> {
                    setStatus(getString(R.string.status_connected, host, port));
                    enableConnectedControls(true);
                    connectButton.setText(R.string.btn_disconnect);
                    setConnectionInputsEnabled(true);
                });
            } catch (IOException e) {
                runOnUiThread(() -> {
                    setStatus(getString(R.string.status_connect_failed, e.getMessage()));
                    setConnectionInputsEnabled(true);
                });
            }
        });
    }

    private void disconnect() {
        networkExecutor.execute(() -> {
            closeQuietly();
            runOnUiThread(this::resetDisconnectedUi);
        });
    }

    private void sendText() {
        String text = textOf(textEditText);
        if (text.isEmpty()) {
            setStatus(getString(R.string.status_err_empty));
            return;
        }
        if (!isConnected()) {
            setStatus(getString(R.string.status_disconnected));
            return;
        }

        // Append {ENTER} if the checkbox is ticked.
        if (sendWithEnterCheckBox.isChecked()) {
            text = text + KEY_ENTER;
        }

        sendRaw(text);
    }

    private void sendSpecialKey(String key) {
        if (!isConnected()) {
            setStatus(getString(R.string.status_disconnected));
            return;
        }
        sendRaw(key);
    }

    private void sendRaw(final String payload) {
        sendButton.setEnabled(false);
        networkExecutor.execute(() -> {
            try {
                out.write(payload.getBytes(StandardCharsets.UTF_8));
                out.flush();
                byte[] buf = new byte[64];
                int n = in.read(buf);
                String reply = n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8).trim() : "";
                runOnUiThread(() -> {
                    setStatus(getString(R.string.status_sent, reply));
                    sendButton.setEnabled(true);
                });
            } catch (IOException e) {
                closeQuietly();
                runOnUiThread(() -> {
                    setStatus(getString(R.string.status_send_failed, e.getMessage()));
                    resetDisconnectedUi();
                });
            }
        });
    }

    private void resetDisconnectedUi() {
        setStatus(getString(R.string.status_disconnected));
        enableConnectedControls(false);
        connectButton.setText(R.string.btn_connect);
        setConnectionInputsEnabled(true);
    }

    private void setConnectionInputsEnabled(boolean enabled) {
        hostEditText.setEnabled(enabled);
        portEditText.setEnabled(enabled);
        connectButton.setEnabled(enabled);
    }

    private void enableConnectedControls(boolean enabled) {
        textEditText.setEnabled(enabled);
        sendButton.setEnabled(enabled);
        sendWithEnterCheckBox.setEnabled(enabled);
        enterButton.setEnabled(enabled);
        backspaceButton.setEnabled(enabled);
        tabButton.setEnabled(enabled);
        upButton.setEnabled(enabled);
        downButton.setEnabled(enabled);
        leftButton.setEnabled(enabled);
        rightButton.setEnabled(enabled);
    }

    private void setStatus(String message) {
        statusTextView.setText(message);
    }

    private static String textOf(TextInputEditText field) {
        Editable e = field.getText();
        return e != null ? e.toString() : "";
    }

    private void closeQuietly() {
        try {
            if (in != null) in.close();
        } catch (IOException ignored) {
        }
        try {
            if (out != null) out.close();
        } catch (IOException ignored) {
        }
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        socket = null;
        out = null;
        in = null;
    }

    @Override
    protected void onDestroy() {
        networkExecutor.execute(this::closeQuietly);
        networkExecutor.shutdown();
        super.onDestroy();
    }
}
