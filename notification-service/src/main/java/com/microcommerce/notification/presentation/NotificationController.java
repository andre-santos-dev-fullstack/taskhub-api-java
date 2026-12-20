package com.microcommerce.notification.presentation;

import com.microcommerce.notification.application.NotificationStore;
import com.microcommerce.notification.domain.NotificationRecord;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Notificações processadas por esta instância, para demonstração. Fica fora do gateway; o front a
 * consulta direto no serviço. Mesmo contrato da versão .NET.
 */
@RestController
class NotificationController {

    private final NotificationStore store;

    NotificationController(NotificationStore store) {
        this.store = store;
    }

    /** As mais recentes primeiro; {@code count} de 1 a 100. */
    @GetMapping("/api/notifications")
    List<NotificationRecord> recent(@RequestParam(defaultValue = "20") int count) {
        return store.getRecent(Math.clamp(count, 1, 100));
    }
}
