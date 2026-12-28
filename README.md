<div align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="88" alt="羊驼记账">
  <h1>Llamedger · 羊驼记账</h1>
  <p>一款离线运行的 Android 自动记账应用。付款后自动记账，退款后更新原账单。</p>
  <p><a href="#开始使用">开始使用</a> · <a href="docs/SMART_RECORDING.md">智能分类与补全</a> · <a href="LICENSE">MIT 许可</a></p>
</div>

## 一笔消费，记一次就好

用微信买一份 35 元的午餐，银行卡和微信各发来一条通知。羊驼识别出同一笔交易后，会把卡号尾号和店名合到一条账单里。商家随后退了 10 元，匹配成功后，这顿午餐的净支出就是 **25 元**。

- **自动分类**　根据商户、商品和你改过的分类判断用途。拿不准的可以在「流水明细 → 待分类」里查看。
- **排除内部转账**　识别出提现、充值或信用卡还款后，不重复计入收支。
- **查看消费趋势**　按周、月或年查看报表，点开分类看明细，也可以导出 CSV。

## 开始使用

1. 在 Android 6.0 及以上设备安装 APK。自己打包可展开下方构建说明。
2. 首次打开时授予**通知使用权**，并确保银行或支付应用已开启交易通知。
3. 照常付款即可。漏记时，打开「设置 → 识别诊断」检查通知是否到达。

**只有金额，没有店名？** 在设置中开启「支付页补全」并授权无障碍服务。微信或支付宝显示支付成功时，羊驼会尝试补全 90 秒内的扣款。Android 14 及以上还可选用实验性截图识别，在成功页点控制中心的「补全账单」。页面受保护或有多笔候选时，可能无法补全。

## 数据留在手机上

默认版本没有联网权限。通知使用权允许应用接收其他应用的通知。羊驼在本机保存银行通知、识别出的支付通知原文，以及用于诊断的通知来源和时间。短信和支付页读取均可选。截图识别默认关闭，仅手动触发，不保存截图。

<details>
<summary><strong>从源码构建与测试 · Windows</strong></summary>

准备 Python 3、JDK 17、Android SDK Platform 33 和 Build Tools 32.0.0。设置 `JAVA_HOME` 和 `ANDROID_SDK_ROOT` 后，在仓库根目录运行以下命令。

```powershell
python build.py
python run_tests.py
python -X utf8 tools/check_resources.py
python tools/check_migration.py
```

安装包生成在 `dist/jizhang-assistant.apk`。覆盖安装需沿用原签名，请妥善保管本地签名文件。

[界面说明](docs/UI.md) · [开发日志](docs/DEVLOG.md)

</details>
