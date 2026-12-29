package net.jeonghyeon.g2;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Single activity. No timer, service binding, or discovery until the user requests it. */
public final class MainActivity extends Activity {
    private static final int BG = 0xff08141e, CARD = 0xff102432, SUB = 0xff203b4b;
    private static final int INK = 0xffeef7fb, MUTE = 0xffafc6d3, MINT = 0xff76e5c5;
    private static final String[] BT = {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
    private static final String[] TABS = {"안경 연결", "음성 · AI", "메뉴"};
    private static final int[] IDS = {1, 4, 5, 6, 7, 8, 11, 48, 266};
    private static final String[] LABELS = {"대시보드", "알림", "번역", "프롬프터", "Even AI", "길 안내", "대화 지원", "터미널", "무음 모드"};
    private static final ExecutorService STORE = Executors.newSingleThreadExecutor();
    private final Set<String> seen = new HashSet<>();
    private final ArrayList<Integer> menu = new ArrayList<>();
    private final Button[] tabs = new Button[TABS.length];
    private final ScrollView[] screens = new ScrollView[TABS.length];
    private SharedPreferences prefs;
    private TextView status, result;
    private LinearLayout devices, menuRows;
    private EditText left, right, sttUrl, sttKey, sttModel, whaleUrl, whaleKey, shortcuts;
    private CheckBox consent, clearStt, clearWhale;
    private Button save, notifications;
    private String pending;
    private int page, nextId = 100;
    private boolean visible;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent in) {
            String message = in.getStringExtra("status");
            if (message != null) status.setText(message);
            String reply = in.getStringExtra("result");
            if (reply != null) {
                result.setText(reply);
                result.setVisibility(View.VISIBLE);
            }
            addDevice(in.getStringExtra("name"), in.getStringExtra("address"));
        }
    };

    @Override protected void onCreate(Bundle state) {
        setTheme(R.style.HubTheme);
        super.onCreate(state);
        prefs = getSharedPreferences("hub", MODE_PRIVATE);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        LinearLayout header = row(root);
        TextView title = label(header, "Whale  /  G2", 21, INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        share(title);
        Button cancel = button(header, "질문 취소", false, v -> command("CANCEL"));
        cancel.setLayoutParams(new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        status = label(root, "", 14, MINT);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("최근 상태")
                .setMessage(status.getText()).setPositiveButton("확인", null).show());
        LinearLayout nav = row(root);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left + dp(16), i.top, i.right + dp(16), i.bottom);
            boolean compact = insets.isVisible(WindowInsets.Type.ime())
                    && getResources().getConfiguration().screenHeightDp < 550;
            header.setVisibility(compact ? View.GONE : View.VISIBLE);
            nav.setVisibility(compact ? View.GONE : View.VISIBLE);
            return insets;
        });
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            tabs[i] = button(nav, TABS[i], false, v -> select(index));
            share(tabs[i]);
            screens[i] = new ScrollView(this);
            screens[i].setId(10 + i);
            root.addView(screens[i], new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        }
        connectionScreen(screen(0));
        voiceScreen(screen(1));
        menuScreen(screen(2), state == null ? prefs.getString("menu", "1,4,5,6,7,8,11,266") : state.getString("draftMenu"));
        if (state != null) pending = state.getString("pending");
        select(state == null ? 0 : state.getInt("page"));
        setContentView(root);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("page", page);
        out.putString("draftMenu", TextUtils.join(",", menu));
        out.putString("pending", pending);
        super.onSaveInstanceState(out);
    }

    // Android 12 lacks the flag; enforce our signature-level permission on that branch.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter("net.jeonghyeon.g2.STATE");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, filter, "net.jeonghyeon.g2.permission.INTERNAL", null);
        visible = true;
        status.setText(prefs.getString("status", "연결 대기 · 안경을 검색해 주세요"));
        updateNotifications();
    }

    @Override protected void onStop() {
        visible = false;
        result.setText("");
        result.setVisibility(View.GONE);
        unregisterReceiver(receiver);
        super.onStop();
    }

    private void select(int i) {
        page = i;
        View focus = getCurrentFocus();
        if (focus != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
        for (int j = 0; j < tabs.length; j++) {
            tabs[j].setSelected(i == j);
            tint(tabs[j], i == j);
            screens[j].setVisibility(i == j ? View.VISIBLE : View.GONE);
        }
    }

    private void connectionScreen(LinearLayout body) {
        LinearLayout scan = card(body, "01   /   내 G2 찾기");
        note(scan, "공식 앱 연결을 해제하고 안경을 가까이 두세요. 검색 결과에서 같은 안경의 왼쪽과 오른쪽을 각각 선택하세요.");
        button(scan, "주변 안경 검색  ·  10초", true, v -> command("SCAN"));
        devices = column();
        scan.addView(devices);
        LinearLayout pair = card(body, "02   /   양쪽 연결");
        left = field(pair, "왼쪽  L", "left", "AA:BB:CC:DD:EE:FF", false);
        right = field(pair, "오른쪽  R", "right", "AA:BB:CC:DD:EE:FF", false);
        LinearLayout actions = row(pair);
        share(button(actions, "연결", true, v -> {
            String l = value(left).toUpperCase(Locale.ROOT), r = value(right).toUpperCase(Locale.ROOT);
            if (!BluetoothAdapter.checkBluetoothAddress(l)) { left.setError("왼쪽 주소를 확인하세요"); return; }
            if (!BluetoothAdapter.checkBluetoothAddress(r) || r.equals(l)) { right.setError("오른쪽 주소를 확인하세요"); return; }
            prefs.edit().putString("left", l).putString("right", r).apply();
            command("CONNECT");
        }));
        share(button(actions, "연결 종료", false, v -> command("STOP")));
        note(pair, "종료하면 자동 재연결도 멈춰요. 다시 연결할 때는 검색 없이 저장된 주소를 사용할 수 있어요.");
        LinearLayout config = card(body, "03   /   앱 권한");
        note(config, "주변 기기 접근은 연결에 필요해요. 알림은 선택 사항이지만 앱 실행 요청을 받으려면 허용해 주세요.");
        if (Build.VERSION.SDK_INT >= 33) notifications = button(config, "알림 허용", false,
                v -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2));
        button(config, "시스템 앱 설정", false, v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + getPackageName()))));
    }

    private void addDevice(String name, String address) {
        if (name == null || !BluetoothAdapter.checkBluetoothAddress(address) || !seen.add(address)) return;
        boolean l = name.contains("_L_");
        if (!l && !name.contains("_R_")) return;
        button(devices, (l ? "왼쪽  ·  " : "오른쪽  ·  ") + name + "\n" + address, false, v -> {
            (l ? left : right).setText(address);
            message(l ? "왼쪽을 선택했어요" : "오른쪽을 선택했어요");
        });
    }

    private void updateNotifications() {
        if (notifications != null) notifications.setVisibility(granted(Manifest.permission.POST_NOTIFICATIONS) ? View.GONE : View.VISIBLE);
    }

    private boolean granted(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

    private void command(String action) { command(action, null); }
    private void command(String action, String text) {
        if (!visible) return;
        if (!granted(BT[0]) || !granted(BT[1])) {
            if ("STOP".equals(action)) { stopService(new Intent(this, HubService.class)); return; }
            if (pending == null) {
                pending = action;
                requestPermissions(BT, 1);
            }
            return;
        }
        if ("SCAN".equals(action)) { devices.removeAllViews(); seen.clear(); }
        Intent intent = new Intent(this, HubService.class).setAction(action);
        if (text != null) intent.putExtra("text", text);
        try { startForegroundService(intent); }
        catch (IllegalStateException | SecurityException e) { message("연결 서비스를 시작할 수 없어요. 앱 권한을 확인하세요."); }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == 1) {
            String action = pending;
            pending = null;
            if (!granted(BT[0]) || !granted(BT[1])) message("앱 설정에서 주변 기기 접근을 허용해 주세요.");
            else if ("SCAN".equals(action) || "CONNECT".equals(action)) command(action);
            else message("주변 기기 접근을 허용했어요. 다시 눌러 주세요.");
        }
        updateNotifications();
    }

    private void voiceScreen(LinearLayout body) {
        LinearLayout voice = card(body, "음성 인식  /  STT");
        consent = check(voice, "안경에서 호출하면 음성 전송 허용", prefs.getBoolean("voice", false));
        note(voice, "허용 후 저장하면 순정 AI 호출 시 발화가 아래 음성 서버로 전송돼요. 바로가기에 없는 질문은 텍스트로 Whale에 전달돼요.");
        sttUrl = field(voice, "음성 서버 주소", "sttUrl", "https://…/v1/audio/transcriptions", false);
        sttModel = field(voice, "모델", "sttModel", "whisper-1", false);
        sttKey = field(voice, "음성 서버 API 키", null, "비워 두면 저장된 키 유지", true);
        clearStt = check(voice, "저장된 음성 서버 키 삭제", false);
        LinearLayout whale = card(body, "Whale  /  딥식쟝");
        whaleUrl = field(whale, "Whale 서버 주소", "whaleUrl", "https://…/ask", false);
        whaleKey = field(whale, "Whale 인증 키", null, "비워 두면 저장된 키 유지", true);
        clearWhale = check(whale, "저장된 Whale 키 삭제", false);
        note(whale, "서버 주소를 바꾸면 해당 키를 다시 입력해야 해요. 비워 두면 기존 키를 삭제해요.");
        LinearLayout custom = card(body, "내 바로가기");
        note(custom, "한 줄에 하나씩 입력하세요. 앱 실행은 알림을 눌러 확인해야 해요.");
        shortcuts = field(custom, "명령어 = 답변 또는 앱", "shortcuts", "인사해=안녕하세요\n지도 열어=app:com.google.android.apps.maps", false);
        save = button(custom, "음성 · AI 설정 저장", true, v -> storeSettings());
        LinearLayout test = card(body, "텍스트로 테스트");
        note(test, "저장된 설정을 사용해 음성 인식 없이 명령을 보내요. 앱을 벗어나면 결과가 지워져요.");
        EditText input = field(test, "질문", null, "지금 몇 시야", false);
        input.setSaveEnabled(false);
        button(test, "테스트 보내기", false, v -> {
            if (value(input).isEmpty()) input.setError("질문을 입력하세요");
            else {
                result.setVisibility(View.GONE);
                command("TEST", value(input));
            }
        });
        result = label(test, "", 16, MINT);
        result.setVisibility(View.GONE);
        result.setSaveEnabled(false);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private static boolean endpoint(EditText field, boolean required) {
        String text = value(field);
        if (text.isEmpty() && !required) return true;
        try {
            URI url = URI.create(text);
            if ("https".equalsIgnoreCase(url.getScheme()) && url.getHost() != null && url.getUserInfo() == null
                    && url.getFragment() == null && url.getQuery() == null) return true;
        } catch (IllegalArgumentException ignored) { }
        field.setError("인증 정보나 쿼리가 없는 HTTPS 주소를 입력하세요");
        field.requestFocus();
        return false;
    }

    private void storeSettings() {
        boolean enabled = consent.isChecked();
        String a = value(sttKey), b = value(whaleKey);
        if (!endpoint(sttUrl, enabled || !a.isEmpty()) || !endpoint(whaleUrl, !b.isEmpty())) return;
        String stt = value(sttUrl), whale = value(whaleUrl);
        boolean deleteA = clearStt.isChecked(), deleteB = clearWhale.isChecked();
        if ((deleteA && !a.isEmpty()) || (deleteB && !b.isEmpty())) {
            message("새 키를 입력했다면 해당 키 삭제 체크를 해제하세요.");
            return;
        }
        SharedPreferences.Editor edit = prefs.edit().putBoolean("voice", enabled)
                .putString("sttUrl", stt).putString("whaleUrl", whale)
                .putString("sttModel", value(sttModel).isEmpty() ? "whisper-1" : value(sttModel))
                .putString("shortcuts", value(shortcuts)).putLong("settingsRevision", System.nanoTime());
        setSaving(true);
        STORE.execute(() -> {
            boolean saved;
            try {
                // Compare inside the serial worker: another save can finish during rotation.
                boolean resetA = deleteA || !stt.equals(prefs.getString("sttUrl", ""));
                boolean resetB = deleteB || !whale.equals(prefs.getString("whaleUrl", ""));
                if (resetA || !a.isEmpty()) Vault.put(this, edit, "sttKey", a);
                if (resetB || !b.isEmpty()) Vault.put(this, edit, "whaleKey", b);
                saved = edit.commit();
            } catch (IllegalStateException e) { saved = false; }
            boolean ok = saved;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                setSaving(false);
                if (ok) {
                    sttKey.setText(""); whaleKey.setText("");
                    clearStt.setChecked(false); clearWhale.setChecked(false);
                    message(enabled ? "저장했어요 · 음성 전송 허용" : "저장했어요 · 음성 전송 꺼짐");
                } else message("저장 실패 · 기기 잠금과 저장 공간을 확인해 주세요.");
            });
        });
    }

    private void setSaving(boolean busy) {
        for (View v : new View[]{save, consent, sttUrl, sttKey, sttModel, clearStt, whaleUrl,
                whaleKey, clearWhale, shortcuts}) v.setEnabled(!busy);
        save.setText(busy ? "저장 중…" : "음성 · AI 설정 저장");
    }

    private void menuScreen(LinearLayout body, String list) {
        for (String part : list.split(",")) {
            for (int id : IDS) if (Integer.toString(id).equals(part.trim()) && !menu.contains(id)) menu.add(id);
        }
        LinearLayout features = card(body, "확장 기능");
        button(features, "내 카드 · 발표 대본", true, v -> startActivity(new Intent(this, PageActivity.class)));
        button(features, "알림 · 길안내 전달", false, v -> startActivity(new Intent(this, MirrorActivity.class)));
        note(features, "음성 예시: ‘카드 일정’, ‘자막 안녕하세요’, ‘영어로 번역해 줘 안녕하세요’");
        LinearLayout card = card(body, "안경 메뉴 편집");
        note(card, "표시할 기능을 5~9개 선택하고 화살표로 순서를 바꾸세요. 체크를 풀어도 기능 자체가 삭제되지는 않아요.");
        menuRows = column();
        card.addView(menuRows);
        drawMenu();
        button(card, "안경에 적용", true, v -> {
            if (menu.size() < 5) { message("5개 이상 선택해 주세요"); return; }
            String ids = TextUtils.join(",", menu);
            new AlertDialog.Builder(this).setTitle("안경 메뉴를 바꿀까요?")
                    .setMessage("현재 메뉴 전체를 선택한 항목으로 바꿔요. 안경에 있던 별도 앱 항목은 목록에서 사라질 수 있어요.")
                    .setNegativeButton("취소", null).setPositiveButton("적용", (d, which) -> {
                        prefs.edit().putString("menu", ids).apply();
                        command("MENU");
                    }).show();
        });
        note(card, "메뉴는 안경에서 읽은 목록이 아니라 앱에 저장한 구성이에요. 표시 가능한 항목은 펌웨어에 따라 달라요.");
    }

    private void drawMenu() {
        menuRows.removeAllViews();
        ArrayList<Integer> all = new ArrayList<>(menu);
        for (int id : IDS) if (!menu.contains(id)) all.add(id);
        for (int id : all) {
            int item = 0;
            while (IDS[item] != id) item++;
            String name = LABELS[item];
            int index = menu.indexOf(id);
            LinearLayout row = row(menuRows);
            CheckBox box = check(row, name, index >= 0);
            box.setId(View.NO_ID);
            share(box);
            box.setOnClickListener(v -> {
                if (index < 0) menu.add(id); else menu.remove(index);
                drawMenu();
            });
            if (index < 0) continue;
            for (int direction : new int[]{-1, 1}) {
                int dest = index + direction;
                Button arrow = button(row, direction < 0 ? "↑" : "↓", false, v -> {
                    java.util.Collections.swap(menu, index, dest);
                    drawMenu();
                });
                arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
                arrow.setContentDescription(name + (direction < 0 ? " 위로" : " 아래로"));
                if (dest < 0 || dest >= menu.size()) arrow.setVisibility(View.INVISIBLE);
            }
        }
    }

    private LinearLayout screen(int index) {
        LinearLayout body = column();
        body.setPadding(0, 0, 0, dp(18));
        screens[index].addView(body);
        return body;
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    private LinearLayout row(LinearLayout into) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        into.addView(l, MATCH_PARENT, WRAP_CONTENT);
        return l;
    }
    private void share(View view) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        lp.setMargins(dp(2), 0, dp(2), 0);
        view.setLayoutParams(lp);
    }
    private LinearLayout card(LinearLayout body, String name) {
        LinearLayout l = column();
        l.setPadding(dp(16), dp(12), dp(16), dp(16));
        l.setBackground(round(CARD, 20));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        p.topMargin = dp(14);
        body.addView(l, p);
        TextView heading = label(l, name, 17, INK);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setAccessibilityHeading(true);
        return l;
    }
    private TextView label(LinearLayout into, String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setPadding(0, dp(6), 0, dp(6));
        into.addView(t, MATCH_PARENT, WRAP_CONTENT);
        return t;
    }
    private void note(LinearLayout into, String value) { label(into, value, 14, MUTE); }
    private EditText field(LinearLayout into, String name, String key, String hint, boolean secret) {
        TextView label = label(into, name, 14, MUTE);
        EditText e = new EditText(this);
        boolean multi = "shortcuts".equals(key);
        e.setId(nextId++);
        label.setLabelFor(e.getId());
        e.setSingleLine(!multi);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD :
                multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        if (multi) { e.setMinLines(3); e.setGravity(Gravity.TOP); }
        e.setTextSize(15); e.setHint(hint); e.setTextColor(INK); e.setHintTextColor(MUTE);
        e.setBackground(round(BG, 12));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setMinHeight(dp(48));
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(multi ? 8192 : 2048)});
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        if (secret) e.setSaveEnabled(false);
        if (key != null) e.setText(prefs.getString(key, ""));
        into.addView(e, MATCH_PARENT, WRAP_CONTENT);
        return e;
    }
    private CheckBox check(LinearLayout into, String label, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setId(nextId++); box.setText(label); box.setMinHeight(dp(48));
        box.setChecked(checked); box.setTextColor(INK); box.setTextSize(15);
        into.addView(box, MATCH_PARENT, WRAP_CONTENT);
        return box;
    }
    private Button button(LinearLayout into, String text, boolean primary, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text); b.setAllCaps(false); b.setTextSize(15);
        b.setMinHeight(dp(48)); b.setMinWidth(0); b.setPadding(dp(8), dp(10), dp(8), dp(10));
        b.setStateListAnimator(null); b.setOnClickListener(click);
        tint(b, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = dp(6);
        into.addView(b, lp);
        return b;
    }
    private void tint(Button b, boolean primary) {
        b.setTextColor(primary ? BG : INK);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x35ffffff), round(primary ? MINT : SUB, 14), null));
    }
    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        return d;
    }
    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }
    private static String value(EditText edit) { return edit.getText().toString().trim(); }
    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
}
