package com.jizhang.assistant.capture;

import android.service.quicksettings.TileService;

/** 用户从控制中心手动发起一次识别。 */
public final class PaymentTile extends TileService {
    @Override public void onClick() {
        if (isLocked()) { PaymentService.feedback("请先解锁手机"); return; }
        PaymentService.request();
    }
}
