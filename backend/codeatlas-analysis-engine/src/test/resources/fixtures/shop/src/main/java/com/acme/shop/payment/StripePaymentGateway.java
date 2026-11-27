package com.acme.shop.payment;

import com.acme.shop.common.Money;
import com.stripe.*;

public class StripePaymentGateway implements PaymentGateway {

    @Override
    public String charge(Money amount) {
        Charge charge = new Charge(amount.cents());
        return charge.getId();
    }
}
