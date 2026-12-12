package cn.youth996.uisite.service;

/**
 * QQ 登录流程中的可展示错误。
 */
public class QqLoginException extends RuntimeException {

    public QqLoginException(String message) {
        super(message);
    }
}
