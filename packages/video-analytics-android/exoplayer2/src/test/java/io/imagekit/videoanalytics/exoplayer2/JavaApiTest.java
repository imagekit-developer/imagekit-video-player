package io.imagekit.videoanalytics.exoplayer2;

import static org.junit.Assert.assertEquals;

import android.app.Application;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.testutil.TestExoPlayerBuilder;
import io.imagekit.videoanalytics.AnalyticsConfig;
import io.imagekit.videoanalytics.AnalyticsHandle;
import io.imagekit.videoanalytics.ErrorInfo;
import io.imagekit.videoanalytics.MappedError;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** The whole public API, called from Java. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class JavaApiTest {
    @Test
    public void wholeApiFromJava() {
        Application context = RuntimeEnvironment.getApplication();
        ExoPlayer player = new TestExoPlayerBuilder(context).build();
        AnalyticsConfig config = new AnalyticsConfig.Builder("ik_test")
                .userId("u1")
                .customDimensions(Collections.singletonMap("cd_1", "a"))
                .mapError(error -> new MappedError(error.getCode() + "_mapped"))
                .debug(true)
                .build();
        AnalyticsConfig kotlinStyle = new AnalyticsConfig("ik_test");
        assertEquals("ik_test", kotlinStyle.getImagekitId());

        AnalyticsHandle handle = ImageKitVideoAnalytics.monitor(context, player, config);
        handle = ImageKitVideoAnalytics.monitor(context, player, config, null);
        handle.setCustomDimensions(Collections.singletonMap("cd_2", "b"));
        assertEquals(Collections.singletonMap("cd_2", "b"), handle.getCustomDimensions());
        handle.reportError(new ErrorInfo("APP_ERROR", "message", null));
        handle.reportError(new ErrorInfo("APP_ERROR"));
        handle.setPlayerSize(360f, 202.5f);
        handle.dispose();
        player.release();
    }
}
