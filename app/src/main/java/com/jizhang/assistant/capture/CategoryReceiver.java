package com.jizhang.assistant.capture;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.jizhang.assistant.App;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.db.SqliteStore;

/** 过期的快捷操作不覆盖补全结果、退款或用户编辑。 */
public final class CategoryReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        long id = intent.getLongExtra("txn_id", 0);
        String category = intent.getAction();
        if (id <= 0 || category == null || !category.matches("餐饮|购物|交通")) return;
        SqliteStore db = App.db();
        synchronized (db) {
            Txn t = db.findTxnById(id);
            if (t == null || !t.isOut() || !t.isActive() || t.isTransfer || t.categoryEdited
                    || !"其他".equals(t.category) || !t.autoCreated) return;
            t.category = category;
            t.categoryEdited = true;
            t.updatedAt = System.currentTimeMillis();
            db.updateTxn(t);
            Notifier.cancel(context, id);
        }
    }
}
