package com.memories.scrap.nativeui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.view.ViewGroup;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class NativePreviewActivityTest {
    @Test
    public void previewCanCloseWithoutReplacingTheAppLauncher() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent launcher = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        assertNotNull(launcher);
        assertNotNull(launcher.getComponent());
        assertEquals("com.memories.scrap.MainActivity", launcher.getComponent().getClassName());

        try (ActivityScenario<NativePreviewActivity> scenario =
                     ActivityScenario.launch(NativePreviewActivity.class)) {
            scenario.onActivity(activity -> {
                ViewGroup content = activity.findViewById(android.R.id.content);
                assertTrue(content.getChildCount() > 0);
                activity.finish();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(Lifecycle.State.DESTROYED, scenario.getState());
        }
    }
}
