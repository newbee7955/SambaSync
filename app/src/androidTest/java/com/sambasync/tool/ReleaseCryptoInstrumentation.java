package com.sambasync.tool;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jcifs.util.Crypto;

/** Device check for a separately installed, same-signature minified APK. */
public final class ReleaseCryptoInstrumentation extends Instrumentation {
    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            if ((getTargetContext().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                throw new IllegalStateException("Install the QA-signed release APK first");
            }
            checkDigest("31d6cfe0d16ae931b73c59d7e0c089c0", Crypto.getMD4().digest());

            // RFC 4493, example 1: AES-CMAC over an empty message.
            Mac mac = Mac.getInstance("AESCMAC", Crypto.getProvider());
            mac.init(new SecretKeySpec(hex("2b7e151628aed2a6abf7158809cf4f3c"), "AES"));
            checkDigest("bb1d6929e95937287fa37d129b756746", mac.doFinal());
            result.putString("qa_crypto", "MD4 and AESCMAC verified");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | LinkageError error) {
            result.putString("qa_error", error.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void checkDigest(String expected, byte[] actual) {
        if (!Arrays.equals(hex(expected), actual)) {
            throw new IllegalStateException("Provider returned an incorrect result");
        }
    }

    private static byte[] hex(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }
}
