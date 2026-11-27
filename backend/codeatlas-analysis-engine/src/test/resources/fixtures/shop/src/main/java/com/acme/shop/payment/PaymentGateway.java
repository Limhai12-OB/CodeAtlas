package com.acme.shop.payment;

import com.acme.shop.common.Money;

public interface PaymentGateway {

    String charge(Money amount);
}
