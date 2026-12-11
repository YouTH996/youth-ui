package cn.youth996.uisite.service;

/**
 * 微信扫码登录流程中的可展示错误。
 */
public class WechatLoginException extends RuntimeException {

    public WechatLoginException(String message) {
        super(message);
    }
}
