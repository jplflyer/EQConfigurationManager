package com.eqconfigurationmanager.desktop;

import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;

import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatLightLaf;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.desktop.enabled", havingValue = "true", matchIfMissing = true)
class MainWindow {

    private final ConfigurableApplicationContext context;
    private final String title;
    private JFrame frame;

    MainWindow(ConfigurableApplicationContext context, @Value("${spring.application.name}") String title) {
        this.context = context;
        this.title = title;
    }

    @EventListener(ApplicationReadyEvent.class)
    void show() throws InterruptedException, InvocationTargetException {
        SwingUtilities.invokeAndWait(() -> {
            if (!FlatLightLaf.setup()) {
                throw new IllegalStateException("Could not initialize FlatLaf");
            }

            frame = new JFrame(title);
            frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent event) {
                    new Thread(context::close, "desktop-shutdown").start();
                }
            });
            frame.add(new JLabel("Ready", SwingConstants.CENTER));
            frame.setSize(480, 300);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            log.info("Desktop window is ready");
        });
    }

    @PreDestroy
    void dispose() {
        SwingUtilities.invokeLater(() -> {
            if (frame != null) {
                frame.dispose();
            }
        });
    }
}
