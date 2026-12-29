package app.smdash.inject;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Личная добавка к блоку SM DASH в настройках Screenmate («Экран»): «Показывать кнопки приложения „Ворота“».
 * В публичную сборку SM Dash не входит — там этого класса нет вовсе. build.sh кладёт его в dex личной
 * сборки рядом с SmdashPanel и вызывает следом за ним.
 *
 * Хозяин значения — приложение «Ворота»: сюда приходит копия через Settings.Global, обратно уходит broadcast
 * (писать Settings.Global из процесса настроек нельзя).
 *
 * Слушатели — именованные классы: d8 из build-tools 34 падает на анонимных (см. SmdashPanel).
 */
public final class VorotaRow implements CompoundButton.OnCheckedChangeListener, View.OnAttachStateChangeListener {
    static final String TAG = "vorota_row";
    static final String PKG = "app.vorota";
    static final String ACTION = "app.vorota.BUTTONS";
    static final String GLOBAL = "vorota_buttons";

    final Context ctx;
    final Switch sw;
    final ContentObserver observer;
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable settle = new Settle(this);
    boolean syncing; // переключили мы сами, по свежему значению, а не пользователь — обратно не слать

    static final class Observer extends ContentObserver {
        final VorotaRow row;
        Observer(VorotaRow row) {
            super(new Handler(Looper.getMainLooper()));
            this.row = row;
        }
        @Override
        public void onChange(boolean selfChange) { row.sync(); }
    }

    VorotaRow(Context ctx) {
        this.ctx = ctx;
        sw = new Switch(ctx);
        observer = new Observer(this);
    }

    /** Зовётся сразу после SmdashPanel.inject с тем же корнем раздела. */
    public static void inject(View sectionRoot) {
        try {
            View found = sectionRoot.findViewWithTag("smdash_block");
            if (!(found instanceof LinearLayout) || found.findViewWithTag(TAG) != null) return;
            LinearLayout block = (LinearLayout) found;
            new VorotaRow(sectionRoot.getContext()).addTo(block, before(block, "Diagnostics"));
        } catch (Throwable t) {
            Log.e("smdash", "vorota row failed", t);
        }
    }

    /** Место перед строкой с таким текстом; не нашлась — в конец блока. */
    static int before(LinearLayout block, String text) {
        for (int i = 0; i < block.getChildCount(); i++) {
            View c = block.getChildAt(i);
            if (c instanceof TextView && text.contentEquals(((TextView) c).getText())) return i;
        }
        return block.getChildCount();
    }

    void addTo(LinearLayout block, int at) {
        SmdashPanel p = new SmdashPanel(ctx); // только ради его шрифтов и отступов
        boolean ru = "ru".equals(ctx.getResources().getConfiguration().getLocales().get(0).getLanguage());

        LinearLayout row = new LinearLayout(ctx);
        row.setTag(TAG);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = p.dp(16);
        row.setLayoutParams(rp);

        TextView title = p.label(ru ? "Показывать кнопки приложения «Ворота»" : "Show “Vorota” app buttons",
                15, SmdashPanel.INK, false, 0f);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(title);

        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{SmdashPanel.STOCK_BLUE, 0xFFECEFF1}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{SmdashPanel.STOCK_BLUE, 0xFF565A60}));
        sync();
        sw.setOnCheckedChangeListener(this);
        row.addView(sw);
        block.addView(row, at);

        TextView hint = p.label(ru ? "Маленький блок с двумя кнопками поверх всех окон, даже поверх Tesla. Его можно передвинуть пальцем."
                : "A small two-button block on top of everything, even the Tesla app. Drag it where you like.",
                12, SmdashPanel.SUB, false, 0f);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = p.dp(2);
        block.addView(hint, at + 1, hp);

        row.addOnAttachStateChangeListener(this);
        if (row.isAttachedToWindow()) onViewAttachedToWindow(row);
    }

    void sync() {
        boolean on = Settings.Global.getInt(ctx.getContentResolver(), GLOBAL, 0) == 1;
        if (sw.isChecked() == on) return;
        syncing = true;
        sw.setChecked(on);
        syncing = false;
    }

    @Override
    public void onCheckedChanged(CompoundButton b, boolean checked) {
        if (syncing) return;
        // «Ворота» могли быть остановлены или выгружены — разбудить, и сразу, а не в фоновой очереди
        ctx.sendBroadcast(new Intent(ACTION).setPackage(PKG).putExtra("on", checked)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND));
        // «Ворота» не ответили или не смогли показать кнопки — вернуть переключатель к тому, что есть на деле
        handler.removeCallbacks(settle);
        handler.postDelayed(settle, 1500);
    }

    static final class Settle implements Runnable {
        final VorotaRow row;
        Settle(VorotaRow row) { this.row = row; }
        @Override
        public void run() { row.sync(); }
    }

    @Override
    public void onViewAttachedToWindow(View v) {
        ContentResolver cr = ctx.getContentResolver();
        cr.registerContentObserver(Settings.Global.getUriFor(GLOBAL), false, observer);
        sync();
    }

    @Override
    public void onViewDetachedFromWindow(View v) {
        ctx.getContentResolver().unregisterContentObserver(observer);
    }
}
