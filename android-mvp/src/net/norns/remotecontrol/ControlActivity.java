package net.norns.remotecontrol;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;

public final class ControlActivity extends Activity {
    private static final int SCREEN_CONSENT = 40;
    private static final int NOTIFICATION_PERMISSION = 41;
    private static final int INK = 0xff162d26;
    private static final int SUBTLE = 0xff3e5a50;
    static boolean hostControlsVisible;
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private LinearLayout hostPanel;
    private Spinner addresses;
    private boolean started;
    private String selectedAddress;
    private Controller controller;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) selectedAddress = state.getString("share_address");
        home();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("share_address", selectedAddress);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        hostControlsVisible = true;
        ShareService.onUiChanged = this::renderHost;
        renderHost();
    }

    @Override protected void onStop() {
        started = false;
        hostControlsVisible = false;
        ShareService.onUiChanged = null;
        super.onStop();
    }

    private void home() {
        disconnect();
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        if ((attributes.flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        frame(true);
        root.addView(title("安卓双控"));
        button(root, "控制其他设备", this::connectForm);
        hostPanel = column();
        root.addView(hostPanel);
        renderHost();
    }

    private void renderHost() {
        if (hostPanel == null || !started) return;
        hostPanel.removeAllViews();
        hostPanel.addView(title("分享本机屏幕"));
        ShareService host = ShareService.current;
        if (host == null) {
            if (ShareService.lastStop != null) hostPanel.addView(text(ShareService.lastStop));
            if (TouchService.current == null) {
                hostPanel.addView(text("允许无障碍服务后，已批准的设备才能操作本机。"));
                button(hostPanel, "打开无障碍设置", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            } else {
                List<String> local = Protocol.localAddresses();
                String previous = addresses == null ? null : (String) addresses.getSelectedItem();
                addresses = new Spinner(this);
                ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, local);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                addresses.setContentDescription("监听地址");
                addresses.setAdapter(adapter);
                if (local.contains(previous)) addresses.setSelection(local.indexOf(previous));
                hostPanel.addView(text("监听地址 · 选择 Tailscale IPv4 或局域网 IPv4"));
                hostPanel.addView(addresses);
                button(hostPanel, "开始分享", this::requestShare);
            }
            return;
        }
        hostPanel.addView(text("正在分享 · 新设备须逐台批准"));
        button(hostPanel, "停止分享", () -> host.stopSharing("已停止分享"));
        String invitation = host.invitation();
        if (invitation != null) {
            button(hostPanel, "复制本轮邀请", () -> {
                ClipData clip = ClipData.newPlainText("安卓双控邀请", invitation);
                android.os.PersistableBundle extras = new android.os.PersistableBundle();
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
                getSystemService(ClipboardManager.class).setPrimaryClip(clip);
            });
        }
        Switch arbitration = new Switch(this);
        arbitration.setText("手势仲裁");
        arbitration.setTextColor(INK);
        arbitration.setMinHeight(dp(48));
        arbitration.setChecked(host.gate.requestedArbitration());
        arbitration.setOnCheckedChangeListener((widget, checked) -> host.setArbitration(checked));
        hostPanel.addView(arbitration);
        if (host.gate.requestedArbitration() != host.gate.arbitration()) {
            hostPanel.addView(text("等待当前手势结束 · 当前" + (host.gate.arbitration() ? "开启" : "关闭")));
        } else {
            hostPanel.addView(text(host.gate.arbitration() ? "已开启 · 忙时拒绝另一台的手势" : "已关闭 · 允许 Android 中断现有手势"));
        }
        for (ShareServer.Peer peer : host.peers()) {
            hostPanel.addView(text(peer.label() + (peer.approved ? " · 已批准" : " · 待批准")));
            if (peer.approved) button(hostPanel, "撤销 " + peer.label(), () -> host.revoke(peer));
            else {
                button(hostPanel, "批准 " + peer.label(), () -> host.approve(peer));
                button(hostPanel, "拒绝 " + peer.label(), () -> host.revoke(peer));
            }
        }
    }

    private void requestShare() {
        selectedAddress = (String) addresses.getSelectedItem();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
            return;
        }
        if (!getSystemService(NotificationManager.class).areNotificationsEnabled()) {
            ShareService.lastStop = "请在系统设置中允许「安卓双控」通知";
            renderHost();
            return;
        }
        exportScreen();
    }

    private void exportScreen() {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        Intent permission = Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        startActivityForResult(permission, SCREEN_CONSENT);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != NOTIFICATION_PERMISSION) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) exportScreen();
        else {
            ShareService.lastStop = "请允许通知，以便分享期间显示状态和停止按钮";
            renderHost();
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == SCREEN_CONSENT && result == RESULT_OK && data != null && selectedAddress != null) {
            startForegroundService(new Intent(this, ShareService.class).setAction(ShareService.START)
                    .putExtra("address", selectedAddress).putExtra("consent", data));
        }
    }

    private void connectForm() {
        if (ShareService.current != null) {
            new android.app.AlertDialog.Builder(this).setMessage("请先停止分享本机屏幕。")
                    .setPositiveButton("确定", null).show();
            return;
        }
        frame(true);
        root.addView(title("连接受控端"));
        EditText name = field("本机名称");
        name.setText(Build.MODEL.length() > 36 ? Build.MODEL.substring(0, 36) : Build.MODEL);
        EditText invitation = field("粘贴完整邀请");
        TextView status = text("");
        root.addView(name);
        root.addView(invitation);
        root.addView(status);
        button(root, "连接并请求控制", () -> {
            try {
                String alias = name.getText().toString().trim();
                if (alias.isEmpty() || alias.length() > 36) throw new IllegalArgumentException("本机名称限 1–36 个字符");
                viewRemote(Protocol.Invitation.parse(invitation.getText().toString()), alias);
            } catch (IllegalArgumentException problem) {
                status.setText(problem.getMessage());
            }
        });
        button(root, "返回", this::home);
    }

    private void viewRemote(Protocol.Invitation invitation, String name) {
        frame(false);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView status = text("正在连接私网地址…");
        header.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        button(header, "断开", this::home);
        root.addView(header);
        RemoteScreen remote = new RemoteScreen(this, gesture -> {
            if (controller != null && controller.send(gesture)) status.setText("等待手势结果");
            else status.setText("当前无法发送 · 请重新操作");
        });
        root.addView(remote, new LinearLayout.LayoutParams(-1, 0, 1));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        controller = new Controller(main, invitation, name, new Controller.Screen() {
            private boolean visible() { return remote.getParent() == root; }
            @Override public void status(String message) { if (visible()) status.setText(message); }
            @Override public void frame(int rev, Bitmap image) {
                if (!visible()) {
                    image.recycle();
                    return;
                }
                if (remote.frame(rev, image)) status.setText("已连接 · 可操作");
            }
            @Override public void ended(String reason) {
                if (visible()) {
                    remote.clear();
                    status.setText(reason);
                }
            }
        });
        controller.start();
    }

    private void disconnect() {
        if (controller == null) return;
        controller.close();
        controller = null;
    }

    private void frame(boolean scroll) {
        hostPanel = null;
        root = column();
        root.setPadding(dp(20), dp(12), dp(20), dp(16));
        if (scroll) {
            ScrollView view = new ScrollView(this);
            view.setFillViewport(true);
            view.addView(root);
            setContentView(view);
        } else setContentView(root);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView title(String value) {
        TextView view = text(value);
        view.setTextSize(26);
        view.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        view.setTextColor(INK);
        view.setPadding(0, dp(16), 0, dp(8));
        return view;
    }

    private TextView text(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(SUBTLE);
        view.setTextSize(15);
        view.setPadding(0, dp(6), 0, dp(6));
        return view;
    }

    private EditText field(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine();
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return field;
    }

    private void button(LinearLayout parent, String label, Runnable action) {
        Button widget = new Button(this);
        widget.setText(label);
        widget.setAllCaps(false);
        widget.setOnClickListener(view -> action.run());
        int width = parent.getOrientation() == LinearLayout.HORIZONTAL ? -2 : -1;
        parent.addView(widget, new LinearLayout.LayoutParams(width, -2));
    }

    private int dp(int pixels) {
        return Math.round(pixels * getResources().getDisplayMetrics().density);
    }

    @Override public void onBackPressed() {
        if (hostPanel == null) home();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        disconnect();
        super.onDestroy();
    }
}
