package com.acme.shop.order;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderServiceImplTest {

    @Test
    void totalOfEmptyOrderIsZero() {
        Order order = new Order();
        assertThat(order.total().cents()).isZero();
    }
}
