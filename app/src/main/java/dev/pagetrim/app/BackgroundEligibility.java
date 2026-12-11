package dev.pagetrim.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class BackgroundEligibility {
  // Critical user-selected components can belong to otherwise ordinary third-party apps.
  static Set<String> protectedApps(Context c) {
    Set<String> packages = new HashSet<>();
    ResolveInfo home =
        c.getPackageManager()
            .resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
    if (home != null && home.activityInfo != null) packages.add(home.activityInfo.packageName);
    String ime =
        Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
    ComponentName input = ime == null ? null : ComponentName.unflattenFromString(ime);
    if (input != null) packages.add(input.getPackageName());
    DevicePolicyManager policy = c.getSystemService(DevicePolicyManager.class);
    List<ComponentName> admins = policy == null ? null : policy.getActiveAdmins();
    if (admins != null) for (ComponentName admin : admins) packages.add(admin.getPackageName());
    AccessibilityManager access = c.getSystemService(AccessibilityManager.class);
    if (access != null) {
      for (AccessibilityServiceInfo service :
          access.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
        ResolveInfo r = service.getResolveInfo();
        if (r != null && r.serviceInfo != null) packages.add(r.serviceInfo.packageName);
      }
    }
    return packages;
  }

  static boolean singleOwner(Context c, PackageInfo p) {
    String[] owners = c.getPackageManager().getPackagesForUid(p.applicationInfo.uid);
    return owners != null && owners.length == 1 && p.packageName.equals(owners[0]);
  }

  private BackgroundEligibility() {}
}
