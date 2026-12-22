package cn.youth996.castsender;

oneway interface IWakeKeyCallback {
    /** 息屏期间检测到音量键，请求恢复面板 */
    void onWakeKey();
}
