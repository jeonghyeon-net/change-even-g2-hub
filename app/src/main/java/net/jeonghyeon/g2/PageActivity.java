package net.jeonghyeon.g2;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Manual EvenHub text presenter. No scan, display takeover or timed scroll on activity launch. */
public final class PageActivity extends Activity {
    private static final String STORE = "cards";
    private static final int MINT = 0xff76e5c5, SUB = 0xffafc6d3;
    private SharedPreferences cards;
    private EditText title, script;
    private TextView status, position, preview;
    private String current = "";
    private List<String> pages = Collections.emptyList();
    private int index;
    private boolean visible;

    /** Reserved local command: 카드 + saved name. No fuzzy matches or app execution. */
    static String voice(Context context, String utterance) {
        String key = PageDeck.voiceKey(utterance);
        if (key == null) return null;
        String stored = context.getSharedPreferences(STORE,MODE_PRIVATE).getString(key,null);
        if (stored == null) return null;
        List<String> deck = PageDeck.split(stored.substring(stored.indexOf('\n') + 1));
        return deck.isEmpty() ? "빈 카드예요." : deck.get(0);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            String msg = intent.getStringExtra("status");
            if (msg != null) status.setText(msg);
        }
    };

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag") // API 31–32 use signature permission.
    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(getPackageName()+".STATE");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver,filter,RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,filter,getPackageName()+".permission.INTERNAL",null);
        visible = true;
    }

    @Override protected void onStop() {
        visible = false;
        unregisterReceiver(receiver);
        super.onStop();
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        cards = getSharedPreferences(STORE,MODE_PRIVATE);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v,insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(i.left+dp(16),i.top,i.right+dp(16),i.bottom);
            return insets;
        });
        LinearLayout top = row(root);
        label(top,"카드  /  프롬프터",20,0xffeef7fb).setTypeface(Typeface.DEFAULT_BOLD);
        button(top,"돌아가기",v -> finish());
        status = label(root,"먼저 메인 화면에서 안경을 연결하세요.",14,MINT);
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        label(content,"‘카드 회의’처럼 말하면 저장한 카드의 첫 장을 AI 화면으로 보내요. 카드 내용은 휴대폰에 평문으로 저장돼요.",14,SUB);
        title = edit(content,"카드 이름 (예: 회의)",24,false);
        script = edit(content,"안경에 띄울 글을 입력하거나 붙여 넣으세요",PageDeck.MAX_CHARS,true);
        LinearLayout tools = row(content);
        button(tools,"저장",v -> save());
        button(tools,"불러오기",v -> choose());
        button(tools,"삭제",v -> delete());
        LinearLayout show = row(content);
        button(show,"미리보기",v -> render(0));
        button(show,"안경에 표시",v -> { render(0); send(false); });
        position = label(content,"",14,MINT);
        preview = label(content,"",15,0xffb1f3cb);
        preview.setMinLines(6);
        preview.setBackgroundColor(0xff102432);
        preview.setPadding(dp(12),dp(10),dp(12),dp(10));
        LinearLayout steps = row(content);
        button(steps,"이전 장 전송",v -> { if (render(-1)) send(false); });
        button(steps,"다음 장 전송",v -> { if (render(1)) send(false); });
        button(content,"안경 페이지 닫기",v -> send(true));
        label(content,"표시 중에는 호출이 막힐 수 있어요. 닫은 뒤 다시 띄우거나 화면이 멈췄다면 메인에서 연결을 종료하고 재연결하세요. 돌아가기만 누르면 닫히지 않아요.",14,SUB);
        setContentView(root);
        if (saved != null) {
            title.setText(saved.getString("title",""));
            script.setText(saved.getString("script",""));
            render(saved.getInt("index"));
        } else render(0);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("title",title.getText().toString());
        out.putString("script",script.getText().toString());
        out.putInt("index",index);
        super.onSaveInstanceState(out);
    }

    private void save() {
        String name = title.getText().toString().replace('\n',' ').replace('\r',' ').trim();
        String key = VoiceClient.normalize(name);
        render(0);
        if (key.isEmpty() || pages.isEmpty()) { status.setText("이름과 내용을 입력하세요."); return; }
        if (!cards.contains(key) && cards.getAll().size() >= 24) { status.setText("최대 24개까지 저장할 수 있어요."); return; }
        String value = name + "\n" + current;
        Runnable store = () -> { cards.edit().putString(key,value).apply(); status.setText("저장했어요."); };
        if (!cards.contains(key)) store.run();
        else new AlertDialog.Builder(this).setTitle("같은 호출 이름의 카드를 바꿀까요?")
                .setNegativeButton("취소",null).setPositiveButton("덮어쓰기",(d,n) -> store.run()).show();
    }

    private void choose() {
        ArrayList<String> names = new ArrayList<>();
        for (Object value : cards.getAll().values()) names.add(value.toString().split("\n",2)[0]);
        if (names.isEmpty()) { status.setText("저장된 카드가 없어요."); return; }
        Collections.sort(names);
        new AlertDialog.Builder(this).setTitle("현재 편집 내용을 대신할 카드")
                .setItems(names.toArray(new String[0]),(d,n) -> {
                    String name = names.get(n);
                    String value = cards.getString(VoiceClient.normalize(name),"");
                    title.setText(name); script.setText(value.substring(value.indexOf('\n')+1));
                    index = 0; render(0);
                }).show();
    }

    private void delete() {
        String key = VoiceClient.normalize(title.getText().toString());
        if (!cards.contains(key)) { status.setText("삭제할 카드 이름을 확인하세요."); return; }
        new AlertDialog.Builder(this).setTitle("저장된 카드를 삭제할까요?")
                .setNegativeButton("취소",null).setPositiveButton("삭제",(d,n) -> {
                    cards.edit().remove(key).apply(); status.setText("저장 목록에서 삭제했어요.");
                }).show();
    }

    private boolean render(int delta) {
        String text = script.getText().toString();
        boolean changed = !text.equals(current);
        if (changed) { current = text; pages = PageDeck.split(current); index = 0; }
        int before = index;
        index = Math.max(0,Math.min(index+delta,pages.size()-1));
        position.setText(pages.isEmpty() ? "미리보기" : (index+1)+" / "+pages.size()+"   ·   예상 배치");
        preview.setText(pages.isEmpty() ? "" : pages.get(index));
        return !pages.isEmpty() && (changed || index != before);
    }

    private void send(boolean close) {
        if (!visible) return;
        if (!close && pages.isEmpty()) { status.setText("전송할 내용이 없어요."); return; }
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            status.setText("먼저 메인 화면에서 주변 기기 권한을 허용하고 연결하세요."); return;
        }
        Intent i = new Intent(this,HubService.class).setAction(close ? "PAGE_CLOSE" : "PAGE");
        if (!close) i.putExtra("text",pages.get(index));
        try { startForegroundService(i); }
        catch (RuntimeException e) { status.setText("연결과 권한을 확인하세요."); }
    }

    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout row(LinearLayout parent) {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        parent.addView(line); return line;
    }
    private TextView label(LinearLayout parent,String text,int size,int color) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextSize(size); view.setTextColor(color);
        view.setPadding(0,dp(7),0,dp(7));
        parent.addView(view); return view;
    }
    private void button(LinearLayout parent, String text, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(text); b.setOnClickListener(action);
        if (parent.getOrientation()==LinearLayout.HORIZONTAL) parent.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        else parent.addView(b);
    }
    private EditText edit(LinearLayout parent,String hint,int max,boolean multi) {
        EditText field = new EditText(this);
        field.setHint(hint); field.setTextSize(16);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setMinLines(multi ? 3 : 1); field.setMaxLines(multi ? 6 : 1);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        parent.addView(field); return field;
    }
}
