package com.orbi.orbi_app;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.orbi.orbi_app.data.SessionManager;
import com.orbi.orbi_app.data.remote.ApiClient;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class SessionManagerTest {

    private static final String PROD_URL = "https://orbi-api-em6s.onrender.com/";

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        context.getSharedPreferences("orbi_session_prefs", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit();
    }

    @Test
    public void defaultServerUrlIsProduction() {
        SessionManager sessionManager = new SessionManager(context);
        assertEquals(PROD_URL, sessionManager.getServerUrl());
        assertEquals(PROD_URL, ApiClient.getBaseUrl(context));
    }

    @Test
    public void legacyServerUrlPreferenceIsIgnoredAndUsesProductionDefault() {
        SharedPreferences prefs = context.getSharedPreferences("orbi_session_prefs", Context.MODE_PRIVATE);
        prefs.edit().putString("server_url", "http://10.0.2.2:8080/").commit();

        SessionManager sessionManager = new SessionManager(context);
        assertEquals(PROD_URL, sessionManager.getServerUrl());
        assertEquals(PROD_URL, ApiClient.getBaseUrl(context));
    }
}
