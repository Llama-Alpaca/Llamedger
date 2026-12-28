package com.jizhang.assistant.capture;

import android.graphics.Bitmap;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.PaymentPage;
import java.util.ArrayList;
import java.util.List;

/** 仅供显式点击磁贴时调用。模型随包分发，位图不写入文件或相册。 */
public final class OfflineOcr {
    private OfflineOcr() {}

    public static void recognize(String pkg, Bitmap image, long at) {
        TextRecognizer reader = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        try {
            reader.process(InputImage.fromBitmap(image, 0)).addOnCompleteListener(task -> {
                try {
                    List<String> lines = new ArrayList<>();
                    if (task.isSuccessful()) {
                        for (Text.TextBlock block : task.getResult().getTextBlocks()) {
                            for (Text.Line line : block.getLines()) lines.add(line.getText());
                        }
                    }
                    Txn result = PaymentPage.parse(pkg, lines, at);
                    if (result == null) PaymentService.feedback("无法确认金额和商户，原账单保留");
                    else Monitor.windowPage(result);
                } finally {
                    image.recycle();
                    reader.close();
                }
            });
        } catch (RuntimeException error) {
            image.recycle();
            reader.close();
            throw error;
        }
    }
}
