package com.deepwater.amber;

import static org.assertj.core.api.Assertions.assertThat;

import com.deepwater.amber.AmberMessageGuard.Warning;
import org.junit.jupiter.api.Test;

class AmberMessageGuardTest {

    @Test
    void contactDetailsAreLinksEmailsAndPhoneNumbersButNotDatesOrTimes() {
        assertThat(AmberMessageGuard.hasContactDetails("look at https://example.com/x"))
                .isTrue();
        assertThat(AmberMessageGuard.hasContactDetails("www.something.dk")).isTrue();
        assertThat(AmberMessageGuard.hasContactDetails("my site is mypage.xyz")).isTrue();
        assertThat(AmberMessageGuard.hasContactDetails("write to anna.k@mail.com"))
                .isTrue();
        assertThat(AmberMessageGuard.hasContactDetails("call +45 12 34 56 78")).isTrue();
        assertThat(AmberMessageGuard.hasContactDetails("mój numer 512-345-678")).isTrue();

        assertThat(AmberMessageGuard.hasContactDetails("Shall we meet on 2026-12-05 at 19:30?"))
                .isFalse();
        assertThat(AmberMessageGuard.hasContactDetails("5.12.2026 o 18.00 pasuje?"))
                .isFalse();
        assertThat(AmberMessageGuard.hasContactDetails("I have 2 cats and 1 dog. Me too!"))
                .isFalse();
        assertThat(AmberMessageGuard.hasContactDetails("I ran 10 km in 55 minutes"))
                .isFalse();
    }

    @Test
    void warningsCoverMoneyInvestingAndMovingToAnotherAppInFourLanguages() {
        assertThat(AmberMessageGuard.warningFor("Could you lend me some money until Friday?"))
                .isEqualTo(Warning.MONEY);
        assertThat(AmberMessageGuard.warningFor("Mogę prosić o przelew? Oddam jutro"))
                .isEqualTo(Warning.MONEY);
        assertThat(AmberMessageGuard.warningFor("Kan du sende penge via MobilePay?"))
                .isEqualTo(Warning.MONEY);
        assertThat(AmberMessageGuard.warningFor("Kannst du mir Geld leihen?")).isEqualTo(Warning.MONEY);
        assertThat(AmberMessageGuard.warningFor("Buy me a gift card please")).isEqualTo(Warning.MONEY);

        assertThat(AmberMessageGuard.warningFor("My uncle taught me crypto trading, I can show you"))
                .isEqualTo(Warning.INVESTMENT);
        assertThat(AmberMessageGuard.warningFor("Zarabiam na kryptowalutach")).isEqualTo(Warning.INVESTMENT);
        assertThat(AmberMessageGuard.warningFor("Invest in bitcoin with me, we send money later"))
                .isEqualTo(Warning.INVESTMENT);

        assertThat(AmberMessageGuard.warningFor("Let's continue on WhatsApp, I'm rarely here"))
                .isEqualTo(Warning.OTHER_APP);
        assertThat(AmberMessageGuard.warningFor("Do you have Telegram?")).isEqualTo(Warning.OTHER_APP);

        assertThat(AmberMessageGuard.warningFor("Hi! How was your Danish lesson today?"))
                .isNull();
        assertThat(AmberMessageGuard.warningFor("I love signals from the sea, and moneyless trips"))
                .isNull();
        assertThat(AmberMessageGuard.warningFor("")).isNull();
    }
}
