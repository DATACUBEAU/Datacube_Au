package au.datacube.app.monetization;

import com.startapp.sdk.adsbase.Ad;
import com.startapp.sdk.adsbase.StartAppAd;
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener;

/** showAd accepting the request is not evidence that a creative was displayed. */
final class WelcomeDisplay {
    static void show(StartAppAd ad, Runnable displayed, Runnable failed) {
        ad.showAd(new AdDisplayListener() {
            @Override public void adDisplayed(Ad item) { displayed.run(); }
            @Override public void adNotDisplayed(Ad item) { failed.run(); }
            @Override public void adHidden(Ad item) { }
            @Override public void adClicked(Ad item) { }
        });
    }
}
