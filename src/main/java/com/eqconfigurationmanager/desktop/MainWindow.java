package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;

import com.eqconfigurationmanager.everquest.EverQuestCatalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Catalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Installation;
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
    private final EverQuestCatalog catalog;
    private final String title;
    private JFrame frame;
    private JComboBox<Installation> installations;
    private DefaultTableModel characters;
    private JLabel status;
    private JButton addFolder;
    private JButton refresh;

    MainWindow(ConfigurableApplicationContext context, EverQuestCatalog catalog,
            @Value("${spring.application.name}") String title) {
        this.context = context;
        this.catalog = catalog;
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
            frame.setContentPane(createContent());
            frame.setSize(700, 420);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            scan(null);
            log.info("Desktop window is ready");
        });
    }

    private JPanel createContent() {
        installations = new JComboBox<>();
        installations.addActionListener(event -> showSelection());
        JLabel installationLabel = new JLabel("Installation");
        installationLabel.setLabelFor(installations);

        addFolder = new JButton("Add Folder…");
        addFolder.addActionListener(event -> chooseFolder());
        refresh = new JButton("Refresh");
        refresh.addActionListener(event -> scan(null));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        actions.add(addFolder);
        actions.add(refresh);
        JPanel toolbar = new JPanel(new BorderLayout(8, 0));
        toolbar.add(installationLabel, BorderLayout.WEST);
        toolbar.add(installations, BorderLayout.CENTER);
        toolbar.add(actions, BorderLayout.EAST);

        characters = new DefaultTableModel(new String[]{"Server", "Character", "Config files"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(characters);
        table.setFillsViewportHeight(true);
        status = new JLabel(" ");

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(toolbar, BorderLayout.NORTH);
        content.add(new JScrollPane(table), BorderLayout.CENTER);
        content.add(status, BorderLayout.SOUTH);
        return content;
    }

    private void chooseFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Add EverQuest Folder");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            scan(chooser.getSelectedFile().toPath());
        }
    }

    private void scan(Path folderToAdd) {
        var selected = (Installation) installations.getSelectedItem();
        addFolder.setEnabled(false);
        refresh.setEnabled(false);
        installations.setEnabled(false);
        status.setText("Scanning EverQuest folders…");

        new SwingWorker<Catalog, Void>() {
            private String preferredDirectory = selected == null ? null : selected.directory();

            @Override
            protected Catalog doInBackground() throws IOException {
                if (folderToAdd == null) {
                    return catalog.refresh();
                }
                Path realPath = folderToAdd.toRealPath();
                preferredDirectory = realPath.toString();
                return catalog.add(realPath);
            }

            @Override
            protected void done() {
                try {
                    var updated = get().installations();
                    installations.setModel(new DefaultComboBoxModel<>(updated.toArray(Installation[]::new)));
                    updated.stream().filter(installation -> installation.directory().equals(preferredDirectory))
                            .findFirst().ifPresent(installations::setSelectedItem);
                    showSelection();
                } catch (ExecutionException e) {
                    log.warn("Could not update the EverQuest catalog", e.getCause());
                    status.setText("Could not update the EverQuest catalog. See the application log.");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("EverQuest scan was interrupted.");
                } finally {
                    installations.setEnabled(installations.getItemCount() > 0);
                    refresh.setEnabled(true);
                    addFolder.setEnabled(true);
                }
            }
        }.execute();
    }

    private void showSelection() {
        characters.setRowCount(0);
        var installation = (Installation) installations.getSelectedItem();
        if (installation == null) {
            status.setText("No EverQuest folders found. Choose Add Folder to register one.");
            return;
        }
        for (var character : installation.characters()) {
            characters.addRow(new Object[]{character.server(), character.name(), character.files().size()});
        }
        if (!installation.available()) {
            status.setText("Folder unavailable. Showing the last saved scan.");
        } else if (installation.characters().isEmpty()) {
            status.setText("No character configuration files found in this folder.");
        } else {
            status.setText(" ");
        }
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
