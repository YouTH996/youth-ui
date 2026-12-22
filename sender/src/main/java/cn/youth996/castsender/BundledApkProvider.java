package cn.youth996.castsender;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 只对外暴露一个文件：内置的 Shizuku 安装包。
 *
 * 系统安装器需要以 content:// 读取安装包（Android 7 起禁止 file:// 直接共享），
 * 因此这里把私有缓存里的 apk 开放给拿到临时授权的调用方。
 */
public class BundledApkProvider extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File cache = getContext() == null ? null : getContext().getCacheDir();
        if (cache == null) {
            throw new FileNotFoundException("无缓存目录");
        }
        File apk = new File(new File(cache, "shizuku"), "shizuku.apk");
        if (!apk.exists()) {
            throw new FileNotFoundException(apk.getAbsolutePath());
        }
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
