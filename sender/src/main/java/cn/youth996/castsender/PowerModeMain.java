package cn.youth996.castsender;

/**
 * adb 联调入口：以 shell uid 通过 app_process 直接切换面板电源模式。
 *
 * 用法：CLASSPATH=<apk> app_process /system/bin cn.youth996.castsender.PowerModeMain 0
 * 参数：0=熄灭面板  2=恢复正常
 */
public final class PowerModeMain {

    public static void main(String[] args) {
        boolean on = args.length == 0 || !"0".equals(args[0]);
        boolean ok = PanelPower.setPanelPower(on);
        System.out.println("setPanelPower(on=" + on + ") -> " + (ok ? "OK" : "FAILED"));
        if (!ok) {
            System.exit(1);
        }
    }

    private PowerModeMain() {
    }
}
