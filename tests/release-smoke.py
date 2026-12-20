"""Exercise StarLedger upgrades from the last pre-3.1 release on a disposable AVD."""
from datetime import datetime, timezone
import os
from pathlib import Path
import re
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET


def run(*args):
    return subprocess.check_output(args, timeout=90).decode("utf-8", errors="replace")


def adb(*args):
    return run("adb", "-s", "emulator-5580", *args)


def shell(*args):
    return adb("shell", *args)


def screenshot(name):
    png = subprocess.check_output(
        ["adb", "-s", "emulator-5580", "exec-out", "screencap", "-p"], timeout=30
    )
    assert png.startswith(b"\x89PNG")
    (results / f"{flavor}-{name}.png").write_bytes(png)


def tree():
    shell("uiautomator", "dump", "/sdcard/ledger-ui.xml")
    return ET.fromstring(adb("exec-out", "cat", "/sdcard/ledger-ui.xml"))


def bounds(node):
    return [int(x) for x in re.findall(r"-?\d+", node.get("bounds"))]


def matches(node, txt, contains=False):
    for attr in ("text", "content-desc"):
        value = node.get(attr, "").strip()
        if value == txt or (contains and txt in value):
            return True
    return False


def wait_node(*labels, contains=False, timeout=24):
    until = time.monotonic() + timeout
    while True:
        nodes = tree()
        for label in labels:
            for node in nodes.iter("node"):
                if matches(node, label, contains):
                    return node
        if time.monotonic() >= until:
            raise AssertionError(f"Missing UI labels {labels}")
        time.sleep(0.4)


def press(node):
    x1, y1, x2, y2 = bounds(node)
    assert x2 > x1 and y2 > y1
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def tap(*labels, **kwargs):
    press(wait_node(*labels, **kwargs))


def launch(package):
    shell("am", "start", "-W", "-n", f"{package}/com.autoledger.wechat.MainActivity")
    wait_node("记一笔")


def release_filename(version, suffix):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version) or suffix not in ("", "-parallel"):
        raise ValueError("Unexpected APK version or variant")
    # The Android IDs and signing certificate were retained across the rename.
    prefix = "StarLedger" if tuple(map(int, version.split("."))) >= (3, 2, 2) else "WeChatAutoLedger"
    return f"{prefix}-{version}{suffix}.apk"


def verify_apk(package, version, suffix):
    apk = Path(os.environ["RUNNER_TEMP"]) / "ledger-apks" / release_filename(version, suffix)
    if not apk.is_file():
        raise FileNotFoundError(f"Missing signed asset {apk.name} in release v{version}")
    fingerprint = "29cc08b49de511b14657f4f42d4ae22cf30ee358ef324dfa59b0fc21b7c6b1dd"
    signature = run("apksigner", "verify", "--print-certs", str(apk))
    # CLI headings can differ across Android SDK versions. Compare the certificate
    # fingerprint only and reject unexpected additional or missing signers.
    certificates = set()
    for line in signature.splitlines():
        if not re.search(r"certificate.*?sha[- ]?256", line, re.I):
            continue
        digest = re.search(r"(?:[a-fA-F0-9]{2}:?){32}(?![a-fA-F0-9])", line)
        if digest:
            certificates.add(digest.group().replace(":", "").lower())
    if certificates != {fingerprint}:
        raise RuntimeError(f"{apk.name} signing certificate mismatch. Expected {fingerprint}, found {certificates or 'no SHA-256 certificate entry'}")
    manifest = run("aapt", "dump", "badging", str(apk))
    if f"package: name='{package}'" not in manifest or f"versionName='{version}{suffix}'" not in manifest:
        raise RuntimeError(f"{apk.name} has an unexpected package or version: {manifest[:160]}")
    if "application-debuggable" in manifest or "android.permission.INTERNET" in manifest:
        raise RuntimeError(f"{apk.name} permits debugging or network access")
    if apk.name.startswith("StarLedger-"):
        label = "星账本·新版" if suffix else "星账本"
        if f"application-label:'{label}'" not in manifest:
            raise RuntimeError(f"{apk.name} should use the launcher label {label}")
    print(f"Verified {apk.name}, {package}, release certificate, offline permissions")
    install = adb("install", "-r", str(apk))
    if "Success" not in install:
        raise RuntimeError(f"{apk.name} install failed: {install}")


def check_upgrade(package, suffix):
    verify_apk(package, "3.0.0", suffix)
    launch(package)
    tap("记一笔")
    wait_node("保存再记")
    fields = [n for n in tree().iter("node") if n.get("class") == "android.widget.EditText"]
    press(min(fields, key=lambda n: bounds(n)[1]))
    shell("input", "text", "68.75")
    stamp = datetime.fromtimestamp(int(shell("date", "+%s").strip()), timezone.utc)
    tap("保存")
    wait_node("1 笔")
    wait_node("68.75", contains=True)
    tap("隐藏金额")
    wait_node("显示金额")
    verify_apk(package, os.environ["NEXT_VERSION"], suffix)
    launch(package)
    wait_node("显示金额")
    assert not any(matches(n, "68.75", True) for n in tree().iter("node"))
    tap("显示金额")
    wait_node("68.75", contains=True)
    wait_node("1 笔")
    print(f"PASS {package}: retained old expense and privacy preference")
    tap("记一笔")
    wait_node("文字记账")
    screenshot("editor")
    tap("关闭编辑")
    return stamp


def choose_statement():
    tap("导入账单")
    try:
        tap("ledger-sample.csv", contains=True, timeout=6)
    except AssertionError:
        tap("Show roots", "Show navigation drawer", "显示根目录", "显示根文件夹")
        tap("Downloads", "下载")
        tap("ledger-sample.csv", contains=True)
    wait_node("核对账单")


def check_import(stamp):
    rows = [
        "商户消费,清风便利店,A,支出,12.34,零钱,支付成功,T1001,人民币",
        "商户消费,清风便利店,A,支出,12.34,零钱,支付成功,T1001,人民币",
        "兼职副业,稿费收入,B,收入,125.80,零钱,已到账,T1002,人民币",
        "退款,清风便利店,C,收入,5.05,零钱,退款成功,T1003,人民币",
        "信用卡还款,信用卡,D,支出,500,储蓄卡,还款成功,T1004,人民币",
        "商户消费,未完成,E,支出,99,零钱,交易关闭,T1005,人民币",
        "其他,非人民币,F,收入,200,储蓄卡,交易成功,T1006,USD",
        "其他,缺方向,G,/,50,零钱,交易成功,T1007,人民币",
        "商户消费,相似,H,支出,68.75,零钱,支付成功,T1008,人民币",
    ]
    path = results / "ledger-sample.csv"
    path.write_text(
        "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,币种\n"
        + "".join(f"{stamp:%Y-%m-%d %H:%M:%S},{row}\n" for row in rows),
        encoding="utf-8-sig"
    )
    dest = "/sdcard/Download/ledger-sample.csv"
    adb("push", str(path), dest)
    shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{dest}")
    choose_statement()
    wait_node("可导入 4 笔，重复 1 笔，未识别或未完成 3 行。")
    wait_node("疑似重复 1")
    screenshot("preview")
    tap("导入 4 笔")
    wait_node("5 笔")
    wait_node("76.04", contains=True)
    wait_node("125.80", contains=True)
    screenshot("home")
    print("PASS CSV: 4 selected, 1 exact + 1 probable duplicate, 3 ignored; 5 entries, 76.04 net, 125.80 income")
    choose_statement()
    wait_node("可导入 0 笔，重复 5 笔，未识别或未完成 3 行。")
    wait_node("疑似重复 1")
    tap("取消")
    wait_node("5 笔")
    print("PASS CSV reimport: already imported rows skipped, probable duplicate still unselected")
    tap("统计")
    tap("年度报告")
    wait_node("查全年明细")
    wait_node("76.04", contains=True)
    wait_node("125.80", contains=True)
    screenshot("annual")
    tap("查全年明细")
    wait_node("查账")
    wait_node("76.04", contains=True)
    screenshot("date-range")
    print("PASS annual totals and drill-down")


if __name__ == "__main__":
    if (os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted"
            or adb("emu", "avd", "name").splitlines()[:1] != ["ledger_ci"]):
        raise RuntimeError("An ephemeral CI device is required")
    results = Path("device-results")
    errors = []
    for flavor, package_id, apk_suffix in [
        ("parallel", "com.autoledger.wechat.next", "-parallel"),
        ("standard", "com.autoledger.wechat", ""),
    ]:
        try:
            timestamp = check_upgrade(package_id, apk_suffix)
            if apk_suffix:
                check_import(timestamp)
        except Exception:
            errors.append(flavor)
            traceback.print_exc()
            screenshot("failure")
            ET.ElementTree(tree()).write(results / f"{flavor}-failure.xml", encoding="utf-8")
    if errors:
        raise RuntimeError(f"Failed release checks: {errors}")
