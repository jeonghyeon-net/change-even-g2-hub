package net.jeonghyeon.g2;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Insets;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.*;

/** No installed-app inventory: only explicitly entered, exact Android package names. */
public final class MirrorActivity extends Activity {
    private LinearLayout column;
    private SharedPreferences prefs;
    private Button permission;

    private CheckBox option(String key,String title) {
        CheckBox box = new CheckBox(this);
        box.setText(title);
        box.setChecked(prefs.getBoolean(key,false));
        column.addView(box);
        return box;
    }
    private void label(String text,int size) {
        TextView t = new TextView(this);
        t.setTextSize(size); t.setText(text);
        t.setPadding(0,16,0,16);
        column.addView(t);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("mirror",MODE_PRIVATE);
        ScrollView page = new ScrollView(this);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(getResources().getDisplayMetrics().density*20);
        page.setOnApplyWindowInsetsListener((v,insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(i.left+pad,i.top+pad,i.right+pad,i.bottom+pad);
            return insets;
        });
        page.addView(column);
        label("안경 알림  /  길 안내",24);
        label("알림 접근을 허용하면 Android가 다른 앱 알림도 이 앱에 제공해요. 아래 목록의 새 알림만 연결된 안경으로 보내며, 제목만으로도 개인정보가 보일 수 있어요. 안경에 남은 알림은 여기서 삭제되지 않아요.",15);
        permission = new Button(this);
        permission.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
            catch (android.content.ActivityNotFoundException e) { Toast.makeText(this,"시스템 설정에서 알림 접근을 확인하세요",Toast.LENGTH_LONG).show(); }
        });
        column.addView(permission);
        CheckBox enable = option("enabled","선택한 앱의 새 알림 제목 전달 · 실험 기능");
        CheckBox body = option("body","일반 알림 본문도 전달");
        CheckBox nav = option("nav","진행 중인 길 안내 알림은 제목과 본문 전달");
        label("허용할 패키지 이름 · 한 줄에 하나씩 정확히 입력하세요. 금융·인증 앱은 제외하세요.",15);
        EditText allowed = new EditText(this);
        allowed.setHint("예: com.google.android.apps.maps");
        allowed.setMinLines(3); allowed.setMaxLines(6);
        allowed.setText(prefs.getString("allowed",""));
        column.addView(allowed);
        label("잠금·방해 금지·음성 사용 중에는 건너뛰어요. 지도나 경로 계산이 아닌 알림 문구이며 누락·지연될 수 있어요. 운전 중 의존하지 마세요. 저장 후 적용돼요.",15);
        Button apply = new Button(this);
        apply.setText("설정 저장");
        apply.setOnClickListener(v -> {
            String packages = allowed.getText().toString().trim();
            if (enable.isChecked() && (packages.isEmpty() || packages.length()>2048 || !packages.matches("[a-zA-Z0-9_.,\\s]+"))) {
                allowed.setError("허용할 앱 패키지 이름을 확인하세요"); return;
            }
            prefs.edit().putBoolean("enabled",enable.isChecked()).putBoolean("body",body.isChecked())
                    .putBoolean("nav",nav.isChecked()).putString("allowed",packages).apply();
            Toast.makeText(this,"알림 설정 저장 완료",Toast.LENGTH_SHORT).show(); finish();
        });
        column.addView(apply);
        setContentView(page);
    }

    @Override protected void onResume() {
        super.onResume();
        boolean enabled = getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this,MirrorService.class));
        permission.setText(enabled ? "알림 접근 허용됨 · 변경" : "시스템에서 알림 접근 설정");
    }
}
