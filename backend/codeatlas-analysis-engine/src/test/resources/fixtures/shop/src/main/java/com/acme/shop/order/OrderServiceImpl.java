package com.acme.shop.order;

import static com.acme.shop.common.Preconditions.requireNonBlank;

import com.acme.shop.payment.PaymentGateway;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class OrderServiceImpl implements OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderServiceImpl.class);

    private final OrderRepository repository;
    private final PaymentGateway payments;

    public OrderServiceImpl(OrderRepository repository, PaymentGateway payments) {
        this.repository = repository;
        this.payments = payments;
    }

    @Override
    public Order place(PlaceOrderCommand command) {
        return place(command, false);
    }

    @Override
    public Order place(PlaceOrderCommand command, boolean express) {
        requireNonBlank(command.customer());
        Order order = new Order();
        command.lines().forEach(order::addLine);
        payments.charge(order.total());
        order.markPaid();
        repository.save(order);
        log.info("Placed order {}", order.getId());
        return order;
    }

    @Override
    public Optional<Order> find(long id) {
        return repository.findById(id);
    }

    public boolean isPaid(long id) {
        return repository.findById(id).map(Order::getStatus).filter(s -> s == OrderStatus.PAID).isPresent();
    }
}
