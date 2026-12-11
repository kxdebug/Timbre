package voice.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import java.util.UUID;

public class ScannerFixtureControlReceiver extends BroadcastReceiver {
  public static final String ACTION = "voice.app.action.SCANNER_FIXTURE_CONTROL";
  private static final String VALIDATION_PACKAGE = "app.timbre.audiobook.validation";
  private static final String SESSION_NONCE = UUID.randomUUID().toString();

  @Override
  public void onReceive(Context context, Intent intent) {
    if (!isOrderedBroadcast()) return;
    try {
      if (!ACTION.equals(intent.getAction())) throw new IllegalArgumentException("Unexpected action");
      if (!VALIDATION_PACKAGE.equals(intent.getStringExtra("targetPackage"))) {
        throw new IllegalArgumentException("Unexpected validation target");
      }
      String method = intent.getStringExtra("method");
      String requestNonce = intent.getStringExtra("nonce");
      if (method == null || requestNonce == null) throw new IllegalArgumentException("Missing fixture request");
      Bundle response;
      if ("bootstrap".equals(method)) {
        if (!UUID.fromString(requestNonce).toString().equals(requestNonce)) {
          throw new IllegalArgumentException("Invalid bootstrap nonce");
        }
        response = new Bundle();
        response.putString("nonce", SESSION_NONCE);
      } else {
        if (!SESSION_NONCE.equals(requestNonce)) throw new IllegalArgumentException("invalid fixture nonce");
        if (!"configure".equals(method) && !"grant".equals(method)
            && !"status".equals(method) && !"revoke".equals(method)) {
          throw new IllegalArgumentException("Unknown fixture method");
        }
        ProviderInfo provider = context.getPackageManager().getProviderInfo(
            new ComponentName(context, ScannerFaultDocumentsProvider.class), 0);
        if (!context.getPackageName().equals(provider.packageName)) {
          throw new IllegalStateException("Fixture provider belongs to another APK");
        }
        Bundle supplied = intent.getBundleExtra("arguments");
        Bundle arguments = supplied == null ? new Bundle() : new Bundle(supplied);
        arguments.putString("package", VALIDATION_PACKAGE);
        response = context.getContentResolver().call(
            Uri.parse("content://" + provider.authority), method, null, arguments);
        if (response == null) throw new IllegalStateException("fixture " + method + " returned no status");
      }
      response.putString("requestNonce", requestNonce);
      response.putString("targetPackage", VALIDATION_PACKAGE);
      response.putString("controlPackage", context.getPackageName());
      response.putInt("controlUid", Process.myUid());
      setResult(Activity.RESULT_OK, null, response);
    } catch (Exception error) {
      setResult(Activity.RESULT_CANCELED,
          error.getClass().getSimpleName() + ": " + error.getMessage(), null);
    }
  }
}
