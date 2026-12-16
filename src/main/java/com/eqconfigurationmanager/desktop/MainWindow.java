package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;

import com.eqconfigurationmanager.everquest.EverQuestCatalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Catalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.CharacterConfig;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Installation;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.MachineSource;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Server;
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
    private Catalog current = new Catalog(List.of());
    private List<CharacterConfig> visibleCharacters = List.of();
    private JTable table;
    private DefaultTableModel characters;
    private JLabel status;
    private JButton addFolder;
    private JButton refresh;
    private JButton manageServers;
    private JButton machineName;
    private JButton setSource;
    private boolean busy;
    private boolean offerMachineName = true;
    private String suggestedMachineName = "";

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
            frame.setSize(790, 420);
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

        characters = new DefaultTableModel(new String[]{"Server", "Character", "Config files", "Source machine"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(characters);
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        status = new JLabel(" ");

        manageServers = new JButton("Manage Servers…");
        manageServers.addActionListener(event -> manageServers());
        machineName = new JButton("Machine Name…");
        machineName.addActionListener(event -> editMachineName());
        setSource = new JButton("Set Source…");
        setSource.addActionListener(event -> editSource());
        setSource.setEnabled(false);
        table.getSelectionModel().addListSelectionListener(
                event -> setSource.setEnabled(!busy && table.getSelectedRow() >= 0));
        JPanel settings = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        settings.add(manageServers);
        settings.add(machineName);
        settings.add(setSource);
        JPanel footer = new JPanel(new BorderLayout(0, 6));
        footer.add(settings, BorderLayout.NORTH);
        footer.add(status, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(toolbar, BorderLayout.NORTH);
        content.add(new JScrollPane(table), BorderLayout.CENTER);
        content.add(footer, BorderLayout.SOUTH);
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
        update("Scanning EverQuest folders…", folderToAdd,
                folderToAdd == null ? catalog::refresh : () -> catalog.add(folderToAdd));
    }

    private void manageServers() {
        JPanel choices = new JPanel();
        choices.setLayout(new BoxLayout(choices, BoxLayout.PAGE_AXIS));
        List<JCheckBox> boxes = new ArrayList<>();
        for (Server server : current.servers()) {
            JCheckBox box = new JCheckBox(server.name(), server.managed());
            choices.add(box);
            boxes.add(box);
        }
        JScrollPane scroll = new JScrollPane(choices);
        scroll.setPreferredSize(new Dimension(260, 180));
        if (JOptionPane.showConfirmDialog(frame, scroll, "Managed Servers", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            List<Server> servers = boxes.stream().map(box -> new Server(box.getText(), box.isSelected())).toList();
            update("Saving server settings…", null, () -> catalog.setManagedServers(servers));
        }
    }

    private void editMachineName() {
        String initialName = current.machineName() == null ? suggestedMachineName : current.machineName();
        JTextField field = new JTextField(initialName, 24);
        JLabel label = new JLabel("Name for this machine");
        label.setLabelFor(field);
        String[] options = {"Save", "Cancel"};
        if (JOptionPane.showOptionDialog(frame, new Object[]{label, field}, "Machine Name",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]) == 0) {
            String name = field.getText();
            if (name.isBlank()) {
                JOptionPane.showMessageDialog(frame, "Enter a name for this machine.");
                return;
            }
            update("Saving machine name…", null, () -> catalog.setMachineName(name));
        }
    }

    private String detectHostname() {
        String computerName = System.getenv("COMPUTERNAME");
        if (computerName != null && !computerName.isBlank()) {
            return computerName.strip();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            log.debug("Could not determine the hostname", e);
            return "";
        }
    }

    private void editSource() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return;
        }
        var character = visibleCharacters.get(row);
        var previous = current.sourceFor(character);
        String[] options = {"This Machine", "Another Machine…", "Unassigned"};
        int choice = JOptionPane.showOptionDialog(frame,
                "Definitive source for " + character.name() + " on " + character.server(), "Source Machine",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options,
                previous == null ? options[2] : options[previous.local() ? 0 : 1]);
        MachineSource source;
        switch (choice) {
            case 0 -> source = new MachineSource(true, null);
            case 1 -> {
                String name = JOptionPane.showInputDialog(frame, "Name of the source machine",
                        previous == null || previous.local() ? "" : previous.name());
                if (name == null) {
                    return;
                }
                if (name.isBlank()) {
                    JOptionPane.showMessageDialog(frame, "Enter the source machine name or choose Unassigned.");
                    return;
                }
                source = new MachineSource(false, name);
            }
            case 2 -> source = null;
            default -> { return; }
        }
        update("Saving character source…", null, () -> catalog.setCharacterSource(character, source));
    }

    private void update(String message, Path folderToAdd, CatalogTask task) {
        var selected = (Installation) installations.getSelectedItem();
        boolean firstLoad = offerMachineName;
        setBusy(true);
        status.setText(message);

        new SwingWorker<Catalog, Void>() {
            private String preferredDirectory = selected == null ? null : selected.directory();
            private String detectedHostname;

            @Override
            protected Catalog doInBackground() throws IOException {
                if (folderToAdd != null) {
                    preferredDirectory = folderToAdd.toRealPath().toString();
                }
                Catalog updated = task.run();
                if (firstLoad && updated.machineName() == null) {
                    detectedHostname = detectHostname();
                }
                return updated;
            }

            @Override
            protected void done() {
                try {
                    current = get();
                    var updated = current.installations();
                    installations.setModel(new DefaultComboBoxModel<>(updated.toArray(Installation[]::new)));
                    updated.stream().filter(installation -> installation.directory().equals(preferredDirectory))
                            .findFirst().ifPresent(installations::setSelectedItem);
                    showSelection();
                    frame.setTitle(current.machineName() == null ? title : title + " — " + current.machineName());
                    if (detectedHostname != null) {
                        suggestedMachineName = detectedHostname;
                        SwingUtilities.invokeLater(() -> {
                            if (frame.isDisplayable()) {
                                editMachineName();
                            }
                        });
                    }
                    offerMachineName = false;
                } catch (ExecutionException e) {
                    log.warn("Could not update the EverQuest catalog", e.getCause());
                    status.setText("Could not update the EverQuest catalog. See the application log.");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("EverQuest catalog update was interrupted.");
                } finally {
                    setBusy(false);
                }
            }
        }.execute();
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        installations.setEnabled(!busy && installations.getItemCount() > 0);
        refresh.setEnabled(!busy);
        addFolder.setEnabled(!busy);
        machineName.setEnabled(!busy);
        manageServers.setEnabled(!busy && !current.servers().isEmpty());
        setSource.setEnabled(!busy && table.getSelectedRow() >= 0);
    }

    private void showSelection() {
        characters.setRowCount(0);
        var installation = (Installation) installations.getSelectedItem();
        visibleCharacters = installation == null ? List.of() : current.managedCharacters(installation);
        if (installation == null) {
            status.setText("No EverQuest folders found. Choose Add Folder to register one.");
            return;
        }
        for (var character : visibleCharacters) {
            characters.addRow(new Object[]{character.server(), character.name(), character.files().size(),
                    current.sourceLabel(character)});
        }
        if (!installation.available()) {
            status.setText("Folder unavailable. Showing the last saved scan.");
        } else if (installation.characters().isEmpty()) {
            status.setText("No character configuration files found in this folder.");
        } else if (visibleCharacters.isEmpty()) {
            status.setText("All characters in this folder are on unmanaged servers.");
        } else {
            status.setText(" ");
        }
    }

    @FunctionalInterface
    private interface CatalogTask {
        Catalog run() throws IOException;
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
