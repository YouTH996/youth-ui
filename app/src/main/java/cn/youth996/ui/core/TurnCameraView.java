package cn.youth996.ui.core;

import android.app.Activity;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

import cn.youth996.ui.R;

/**
 * 转向小窗的直连摄像头画面
 *
 * 与旧方案（把原厂 360 拉进虚拟屏再裁切）不同：这里只创建一个
 * TextureView 悬浮窗，把它的 SurfaceTexture 通过 ContentProvider
 * 交给 accore（shell 进程），由 accore 打开 AVMCamera 后把画面
 * 零拷贝直出到纹理上，桌面只负责渲染。
 *
 * 纹理内容为摄像头原始画面（1280x720），窗口按裁切区域比例显示。
 */
public final class TurnCameraView {

    private static final String TAG = "TurnCameraView";

    /** 摄像头原始画面尺寸（本车 AVMCamera id=1 固定 1280x720） */
    public static final int FRAME_WIDTH = 1280;
    public static final int FRAME_HEIGHT = 720;

    public interface Listener {
        /** 纹理可用：可以在这里把 Surface 交给 accore 启动取流 */
        void onSurfaceReady(SurfaceTexture surfaceTexture);

        /** 纹理销毁（窗口关闭或系统重建），需要停止取流 */
        void onSurfaceLost();

        /** 纹理收到新的一帧画面：用于判断取流是否真的有画面输出 */
        void onFrame();

        /** 用户点击了关闭按钮 */
        void onCloseRequested();
    }

    private Activity host;
    private Listener listener;
    private View card;
    private TextureView textureView;
    private WindowManager windowManager;
    private WindowManager.LayoutParams windowParams;
    private FrameLayout overlayRoot;
    private FrameLayout.LayoutParams inlineParams;
    private boolean showing;

    private float cropLeft;
    private float cropTop = 0f;
    private float cropRight = 1f;
    private float cropBottom = 1f;
    private boolean mirror;
    private boolean flipVertical;

    public boolean isShowing() {
        return showing;
    }

    /**
     * 打开小窗并等待纹理就绪
     *
     * 优先使用无障碍服务的系统悬浮层（层级高于地图等应用悬浮窗），
     * 无障碍不可用时退化为桌面 Activity 内视图。
     */
    public boolean show(Activity activity, int x, int y, int width, int height, Listener listener) {
        if (activity == null || width <= 0 || height <= 0) {
            return false;
        }
        hide();
        host = activity;
        this.listener = listener;
        card = LayoutInflater.from(activity).inflate(R.layout.layout_pip_card, null, false);
        textureView = card.findViewById(R.id.pip_card_texture);
        ImageView icon = card.findViewById(R.id.pip_card_icon);
        try {
            icon.setImageDrawable(activity.getPackageManager()
                    .getApplicationIcon(activity.getPackageName()));
        } catch (Exception ignored) {
        }
        card.findViewById(R.id.pip_card_close).setOnClickListener(v -> {
            if (this.listener != null) {
                this.listener.onCloseRequested();
            }
        });
        setupDrag();
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int w, int h) {
                surfaceTexture.setDefaultBufferSize(FRAME_WIDTH, FRAME_HEIGHT);
                applyTransform();
                if (TurnCameraView.this.listener != null) {
                    TurnCameraView.this.listener.onSurfaceReady(surfaceTexture);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture, int w, int h) {
                applyTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
                if (TurnCameraView.this.listener != null) {
                    TurnCameraView.this.listener.onSurfaceLost();
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) {
                if (TurnCameraView.this.listener != null) {
                    TurnCameraView.this.listener.onFrame();
                }
            }
        });
        if (!attachWindow(x, y, width, height)) {
            card = null;
            textureView = null;
            return false;
        }
        showing = true;
        // TextureView 已可用时（复用的 View 层级）立即回调
        if (textureView.getSurfaceTexture() != null) {
            textureView.getSurfaceTexture().setDefaultBufferSize(FRAME_WIDTH, FRAME_HEIGHT);
            applyTransform();
            if (this.listener != null) {
                this.listener.onSurfaceReady(textureView.getSurfaceTexture());
            }
        }
        Log.i(TAG, "摄像头小窗已打开 " + width + "x" + height + " @" + x + "," + y);
        return true;
    }

    private boolean attachWindow(int x, int y, int width, int height) {
        windowManager = overlayWindowManager();
        if (windowManager != null) {
            overlayRoot = new FrameLayout(host);
            overlayRoot.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    width, height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = x;
            params.y = y;
            params.setTitle("turn-camera-overlay");
            try {
                windowManager.addView(overlayRoot, params);
                windowParams = params;
                return true;
            } catch (Exception e) {
                Log.e(TAG, "添加系统悬浮窗失败，退化为桌面内窗口: " + e.getMessage());
                overlayRoot = null;
                windowManager = null;
            }
        }
        ViewGroup parent = (ViewGroup) host.getWindow().getDecorView();
        inlineParams = new FrameLayout.LayoutParams(width, height);
        inlineParams.leftMargin = x;
        inlineParams.topMargin = y;
        parent.addView(card, inlineParams);
        return true;
    }

    private WindowManager overlayWindowManager() {
        YouthAccessibilityService service = YouthAccessibilityService.getInstance();
        if (service == null) {
            return null;
        }
        return (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
    }

    /** 拖动：仅顶部标题条区域响应，避免吞掉画面触摸 */
    private void setupDrag() {
        View header = card.findViewById(R.id.pip_card_header);
        header.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int startX;
            private int startY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = windowParams != null ? windowParams.x
                                : (inlineParams != null ? inlineParams.leftMargin : 0);
                        startY = windowParams != null ? windowParams.y
                                : (inlineParams != null ? inlineParams.topMargin : 0);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int x = (int) (startX + event.getRawX() - downX);
                        int y = (int) (startY + event.getRawY() - downY);
                        moveTo(x, y);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /** 移动小窗到指定位置（与拖拽共用同一套布局更新） */
    public void moveTo(int x, int y) {
        if (windowParams != null && windowManager != null && overlayRoot != null) {
            windowParams.x = x;
            windowParams.y = y;
            try {
                windowManager.updateViewLayout(overlayRoot, windowParams);
            } catch (Exception ignored) {
            }
        } else if (inlineParams != null && card != null) {
            inlineParams.leftMargin = x;
            inlineParams.topMargin = y;
            card.setLayoutParams(inlineParams);
        }
    }

    /** 设置裁切区域（相对摄像头原始画面 0~1） */
    public void setCrop(float left, float top, float right, float bottom,
                        boolean mirror, boolean flipVertical) {
        this.cropLeft = left;
        this.cropTop = top;
        this.cropRight = right;
        this.cropBottom = bottom;
        this.mirror = mirror;
        this.flipVertical = flipVertical;
        applyTransform();
    }

    /** 按裁切参数缩放纹理，窗口里只显示需要的视角区域 */
    private void applyTransform() {
        TextureView view = textureView;
        if (view == null) {
            return;
        }
        int viewWidth = view.getWidth();
        int viewHeight = view.getHeight();
        float cropWidth = Math.max(0.01f, cropRight - cropLeft);
        float cropHeight = Math.max(0.01f, cropBottom - cropTop);
        if (viewWidth <= 0 || viewHeight <= 0) {
            return;
        }
        // TextureView 默认把整帧拉伸铺满视图，所以换算都在视图坐标系里做：
        // 裁切区域在视图里的位置与大小
        float cropLeftPx = cropLeft * viewWidth;
        float cropTopPx = cropTop * viewHeight;
        float cropWidthPx = cropWidth * viewWidth;
        float cropHeightPx = cropHeight * viewHeight;
        float scaleX = viewWidth / cropWidthPx;
        float scaleY = viewHeight / cropHeightPx;
        Matrix matrix = new Matrix();
        matrix.setScale(mirror ? -scaleX : scaleX, flipVertical ? -scaleY : scaleY);
        matrix.postTranslate(
                mirror ? viewWidth + cropLeftPx * scaleX : -cropLeftPx * scaleX,
                flipVertical ? viewHeight + cropTopPx * scaleY : -cropTopPx * scaleY);
        view.setTransform(matrix);
    }

    public void hide() {
        showing = false;
        Listener current = listener;
        listener = null;
        if (current != null) {
            current.onSurfaceLost();
        }
        TextureView view = textureView;
        textureView = null;
        if (view != null) {
            view.setSurfaceTextureListener(null);
        }
        if (windowManager != null && overlayRoot != null) {
            try {
                windowManager.removeView(overlayRoot);
            } catch (Exception ignored) {
            }
        } else if (card != null && card.getParent() instanceof ViewGroup) {
            ((ViewGroup) card.getParent()).removeView(card);
        }
        overlayRoot = null;
        windowParams = null;
        windowManager = null;
        inlineParams = null;
        card = null;
        host = null;
        Log.i(TAG, "摄像头小窗已关闭");
    }

    /** 屏幕可用尺寸，供调用方计算窗口位置 */
    public static int[] screenSize(Activity activity) {
        DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        return new int[]{metrics.widthPixels, metrics.heightPixels};
    }
}
