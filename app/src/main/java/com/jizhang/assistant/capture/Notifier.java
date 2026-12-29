package com.jizhang.assistant.capture;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.jizhang.assistant.R;
import com.jizhang.assistant.ui.MainActivity;
import com.jizhang.assistant.ui.AddTxnActivity;
import com.jizhang.assistant.core.model.Txn;

/** 通知工具：负责通知渠道与「记账结果」提醒。 */
public final class Notifier {

    private Notifier() {}

    /** 记账结果通知（识别到消费/退款时提示） */
    public static final String CH_RECORD = "jz_record";
    /** 后台常驻通知 */
    public static final String CH_KEEP = "jz_keepalive";

    public static final int ID_KEEPALIVE = 1001;
    private static final int ID_RECORD = 2000;

    public static void ensureChannels(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel record = new NotificationChannel(
                CH_RECORD, "记账提醒", NotificationManager.IMPORTANCE_DEFAULT);
        record.setDescription("自动识别到消费、退款时提示");
        nm.createNotificationChannel(record);

        NotificationChannel keep = new NotificationChannel(
                CH_KEEP, "后台运行", NotificationManager.IMPORTANCE_MIN);
        keep.setDescription("保持自动记账在后台运行");
        keep.setShowBadge(false);
        nm.createNotificationChannel(keep);
    }

    private static PendingIntent contentIntent(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(c, 0, i, flags);
    }

    /** 弹一条记账结果 */
    public static void record(Context c, String title, String text, Txn txn) {
        ensureChannels(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(c, CH_RECORD);
        } else {
            b = new Notification.Builder(c);
        }
        b.setSmallIcon(R.drawable.ic_stat_jz)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent(c))
                .setAutoCancel(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            b.setColor(0xFF6FA08E);
        }
        int id = ID_RECORD + (int) (System.currentTimeMillis() % 1000);
        if (txn == null) {
            nm.notify(id, b.build());
            return;
        }
        Intent edit = new Intent(c, AddTxnActivity.class).putExtra("txn_id", txn.id);
        b.setContentIntent(PendingIntent.getActivity(c, (int)txn.id, edit,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        b.setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE);
        if ("其他".equals(txn.category) && !txn.categoryEdited) {
            for (String cat : new String[]{"餐饮", "购物", "交通"}) {
                Intent action = new Intent(c, CategoryReceiver.class).setAction(cat).putExtra("txn_id", txn.id);
                PendingIntent pi = PendingIntent.getBroadcast(c, (int)txn.id, action,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                b.addAction(new Notification.Action.Builder(null, cat, pi).build());
            }
        }
        nm.notify("txn-" + txn.id, ID_RECORD, b.build());
    }

    public static void cancel(Context c, long id) {
        NotificationManager nm = (NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel("txn-" + id, ID_RECORD);
    }

    /** 常驻通知（前台服务用） */
    public static Notification keepAlive(Context c, String text) {
        ensureChannels(c);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(c, CH_KEEP);
        } else {
            b = new Notification.Builder(c);
        }
        b.setSmallIcon(R.drawable.ic_stat_jz)
                .setContentTitle("自动记账运行中")
                .setContentText(text)
                .setContentIntent(contentIntent(c))
                .setOngoing(true);
        return b.build();
    }
}
