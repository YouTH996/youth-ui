package cn.youth996.castsender;

import cn.youth996.castsender.IWakeKeyCallback;

interface IPowerMode {
    /**
     * 切换物理面板电源模式
     *
     * @param on true 恢复显示，false 熄灭面板（不锁屏、不断流）
     */
    boolean setPanelPower(boolean on);

    /**
     * 开始监听音量键：真关屏时触摸会随面板断电，用它来唤醒
     */
    void startWakeKeyWatch(IWakeKeyCallback callback);

    /**
     * 停止监听音量键
     */
    void stopWakeKeyWatch();

    /** 仅注入默认屏幕上的单指触控，不接收命令行或按键。 */
    boolean injectTouch(int action, float x, float y, long downTime);
}
