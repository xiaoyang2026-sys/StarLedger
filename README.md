<p align="center">
  <img src="app/src/main/res/drawable-xxxhdpi/ledger_planet.png" width="158" alt="">
</p>

<h1 align="center">星账本 · StarLedger</h1>

<p align="center">一款把数据留在手机里的 Android 记账应用。无需注册，离线可用。</p>

<p align="center">
  <a href="https://github.com/xiaoyang2026-sys/StarLedger/releases/latest">下载最新版</a> ·
  <a href="docs/GUIDE.md">使用指南</a> ·
  <a href="docs/PRIVACY.md">隐私与权限</a> ·
  <a href="docs/DEVELOPMENT.md">从源码构建</a>
</p>

<p align="center">
  <img src="docs/images/home.png" width="31%" alt="明细页展示本月净支出、预算余额和每日流水">
  <img src="docs/images/insights.png" width="31%" alt="统计页展示收支趋势与分类占比">
  <img src="docs/images/editor.png" width="31%" alt="记账页选择交易类型、分类和账户">
</p>

<p align="center"><sub>界面示例使用 3.0 版和虚构账单。首次安装时账本为空。</sub></p>

## 安装与更新

支持 Android 8.0 及以上。两个版本功能相同，账本彼此独立，下载其中一个即可。

| 使用场景 | 下载 3.2.2 | 安装后显示 |
| --- | --- | --- |
| 原来用「微记账·新版」，或想保留旧应用单独试用 | [并排版 APK](https://github.com/xiaoyang2026-sys/StarLedger/releases/download/v3.2.2/StarLedger-3.2.2-parallel.apk) | 星账本·新版 |
| 初次安装，或原来用同签名的「微记账」 | [标准版 APK](https://github.com/xiaoyang2026-sys/StarLedger/releases/download/v3.2.2/StarLedger-3.2.2.apk) | 星账本 |

**更新前先备份。** 在「我的 → 导入与备份」保存 JSON，选择与旧应用对应的版本覆盖安装。如果使用早期调试版或遇到签名冲突，请保留旧应用，按[迁移说明](docs/GUIDE.md#更新换机和隐私)导入并排版。两版同时安装时，建议只在其中一版开启自动记账。

## 记好一笔账

- **日常收支**　输入“昨天 买菜 38.50 微信”，核对金额、日期和账户后保存。可以给生活、旅行分别建账本，设置预算并查看月度和年度统计。
- **多人分摊**　聚餐时先付全款，AA 分摊会把自己承担的支出和待收回的垫款分开。朋友还款时记为收回本金。
- **资金往来**　账户互转、信用卡还款和借还本金单独记录。手续费、利息可以另记，退款和报销按到账日抵减净支出。
- **批量对账**　导入微信、支付宝或银行的 CSV、XLSX 账单，预览新增、补全和疑似重复项。可用[虚构账单样表](docs/statement-example.csv)在独立账本里试用。

## 微信支付和红包

手动记账无需开启通知读取或无障碍服务。需要自动记账时，可在首页「自动记账」按需开启。

| 遇到的情况 | 可以怎么做 |
| --- | --- |
| 账单只显示“微信支付” | 打开微信支付消息，显示带店名、时间和金额的卡片。唯一匹配时会补全商户，也可主动选择截图识别。 |
| 发红包后直接回到聊天页 | 开启微信页面识别后，应用尝试将填写的总金额与新发出的红包卡片配对。 |
| 别人发来个人或群红包 | 自己拆开红包，在显示本人到账金额的页面稍作停留。尚未领取的红包不计入收入。 |

识别效果受微信版本、系统权限和可见内容影响。遇到漏记，先查看「我的 → 待确认交易」，再决定是否补记。[查看识别设置和排查步骤](docs/GUIDE.md#自动记账与微信红包)

## 数据与反馈

账本保存在本机，换机前请自行备份。导出的 JSON 和 CSV 是明文文件，请妥善保管。[了解数据如何处理](docs/PRIVACY.md)

[反馈问题或提出建议](https://github.com/xiaoyang2026-sys/StarLedger/issues/new/choose)时，请注明系统版本、应用版本和复现步骤，用虚构示例代替真实交易。请勿公开账单、订单号、收款码或聊天截图。
