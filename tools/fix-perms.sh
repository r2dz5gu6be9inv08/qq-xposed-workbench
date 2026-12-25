#!/system/bin/sh
# 重装 qqxw-shell 后必须跑一次：修复 storage appops，否则壳读 /sdcard EACCES → 假「未激活」
# 根因：ih_tools 重装后 granted=true 但 appops 里 READ/WRITE_EXTERNAL_STORAGE = ignore
# 注意：appops set --uid <包名> 无效（实测仍 ignore），必须用 --uid <数字 uid>。
PKG=com.operit.qqxposed.workbench
UID_NUM=$(dumpsys package $PKG | grep -m1 'userId=' | sed 's/.*userId=//' | tr -d ' ')

pm grant $PKG android.permission.READ_EXTERNAL_STORAGE
pm grant $PKG android.permission.WRITE_EXTERNAL_STORAGE
# 必须同时设「包级」和「uid-mode」两级 appops（两级独立，只设 uid 级会漏：包级仍 ignore）
appops set $PKG READ_EXTERNAL_STORAGE allow
appops set $PKG WRITE_EXTERNAL_STORAGE allow
appops set --uid $UID_NUM READ_EXTERNAL_STORAGE allow
appops set --uid $UID_NUM WRITE_EXTERNAL_STORAGE allow
appops set $PKG 10008 allow
am broadcast -n $PKG/.PingReceiver

echo "uid=$UID_NUM"
echo '--- package-level ---'; appops get $PKG | grep -i storage
echo '--- uid-mode ---'; appops get --uid $UID_NUM | grep -i storage
echo '两者都应只剩 LEGACY_STORAGE: allow'
