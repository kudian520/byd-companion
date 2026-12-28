package com.bydcompanion.car;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * 应用内更新安装包的内容提供器（替代 androidx FileProvider，零第三方依赖）。
 * 只开放 cacheDir 下的安装包，供系统安装器通过 content:// URI 读取。
 */
public class UpdateProvider extends ContentProvider {
    public static String authority(Context context) {
        return context.getPackageName() + ".updateprovider";
    }

    public static Uri uriFor(Context context, File file) {
        return Uri.parse("content://" + authority(context) + "/update/" + file.getName());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        Context ctx = getContext();
        if (ctx == null || name == null || !name.endsWith(".apk")) {
            throw new FileNotFoundException("invalid update uri: " + uri);
        }
        try {
            File cacheDir = ctx.getCacheDir().getCanonicalFile();
            File file = new File(cacheDir, name).getCanonicalFile();
            if (!file.getParentFile().equals(cacheDir) || !file.isFile()) {
                throw new FileNotFoundException("file not allowed: " + name);
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            FileNotFoundException fnf = new FileNotFoundException(e.getMessage());
            fnf.initCause(e);
            throw fnf;
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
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
