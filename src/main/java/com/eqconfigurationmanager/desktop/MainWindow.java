package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;

import com.eqconfigurationmanager.discovery.MachineHostname;
import com.eqconfigurationmanager.discovery.PeerDiscovery;
import com.eqconfigurationmanager.everquest.ConfigurationCopy;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.Choice;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportRequest;
import com.eqconfigurationmanager.everquest.EverQuestCatalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Catalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.CharacterConfig;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Installation;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.MachineSource;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Server;
import com.eqconfigurationmanager.transfer.RemoteCopies;
import com.formdev.flatlaf.FlatLightLaf;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.desktop.enabled", havingValue = "true", matchIfMissing = true)
class MainWindow {

    private final ConfigurableApplicationContext context;
    private final EverQuestCatalog catalog;
    private final PeerDiscovery discovery;
    private final ConfigurationCopy configurationCopy;
    private final RemoteCopies remoteCopies;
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
    private JButton copy;
    private boolean busy;
    private boolean offerMachineName = true;
    private String suggestedMachineName = "";

    MainWindow(ConfigurableApplicationContext context, EverQuestCatalog catalog, PeerDiscovery discovery,
            ConfigurationCopy configurationCopy, RemoteCopies remoteCopies,
            @Value("${spring.application.name}") String title) {
        this.context = context;
        this.catalog = catalog;
        this.discovery = discovery;
        this.configurationCopy = configurationCopy;
        this.remoteCopies = remoteCopies;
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
        copy = new JButton("Copy…");
        copy.setEnabled(false);
        JPopupMenu copyActions = new JPopupMenu();
        for (CopyDialog.Reason reason : CopyDialog.Reason.values()) {
            JMenuItem action = new JMenuItem(reason.label);
            action.addActionListener(event -> copy(reason));
            copyActions.add(action);
        }
        copy.addActionListener(event -> copyActions.show(copy, 0, copy.getHeight()));
        table.getSelectionModel().addListSelectionListener(event -> updateCharacterActions());
        JPanel settings = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        settings.add(manageServers);
        settings.add(machineName);
        settings.add(setSource);
        settings.add(copy);
        JButton peers = new JButton("Peers…");
        peers.addActionListener(event -> PeersDialog.show(frame, discovery, remoteCopies));
        settings.add(peers);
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

    private void copy(CopyDialog.Reason reason) {
        int row = table.getSelectedRow();
        var installation = (Installation) installations.getSelectedItem();
        if (installation == null || !installation.available()) {
            return;
        }
        var character = row < 0 ? null : visibleCharacters.get(row);
        Catalog inventory = current;
        setBusy(true);
        status.setText("Looking up copy sources…");
        new SwingWorker<CopySources, Void>() {
            @Override
            protected CopySources doInBackground() throws InterruptedException, ExecutionException {
                return findCopySources(inventory);
            }

            @Override
            protected void done() {
                try {
                    setBusy(false);
                    openCopyDialog(reason, installation, character, inventory, get());
                } catch (ExecutionException e) {
                    log.warn("Could not load copy sources", e.getCause());
                    status.setText("Could not load copy sources.");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("Copy source lookup was interrupted.");
                }
            }
        }.execute();
    }

    private CopySources findCopySources(Catalog inventory) throws InterruptedException, ExecutionException {
        var sources = new ArrayList<CopyDialog.Source>();
        var local = ConfigurationCopy.choices(inventory);
        for (Choice choice : local) {
            sources.add(new CopyDialog.Source(choice, null, null));
        }
        var unavailable = new ArrayList<String>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var queries = discovery.snapshot().stream().filter(PeerDiscovery.Peer::online)
                    .map(peer -> workers.submit(() -> {
                        try {
                            return new PeerSources(peer, remoteCopies.choices(peer));
                        } catch (RemoteCopies.AccessDenied e) {
                            return new PeerSources(peer, List.of());
                        } catch (IOException | JacksonException e) {
                            log.debug("Could not load copy sources from {}", peer.name(), e);
                            return new PeerSources(peer, null);
                        }
                    })).toList();
            for (var query : queries) {
                var result = query.get();
                if (result.choices() == null) {
                    unavailable.add(result.peer().name());
                    continue;
                }
                for (var choice : result.choices()) {
                    if (inventory.isManaged(choice.persona().server())) {
                        sources.add(new CopyDialog.Source(null, result.peer(), choice));
                    }
                }
            }
        }
        return new CopySources(List.copyOf(sources), local, List.copyOf(unavailable));
    }

    private void openCopyDialog(CopyDialog.Reason reason, Installation installation, CharacterConfig character,
            Catalog inventory, CopySources results) {
        if (results.sources().isEmpty()) {
            status.setText("No copy sources available.");
            JOptionPane.showMessageDialog(frame, "Add a local copy source or allow this machine to copy in Peers on the source PC.");
            return;
        }
        CopyDialog.Source selected = null;
        if (character != null) {
            var candidates = results.sources().stream()
                    .filter(source -> source.persona().name().equalsIgnoreCase(character.name())
                            && source.persona().server().equals(character.server())).toList();
            var assigned = inventory.sourceFor(character);
            if (reason == CopyDialog.Reason.OTHER_MACHINE && assigned != null && !assigned.local()) {
                selected = candidates.stream().filter(source -> source.peer() != null
                        && source.peer().name().equalsIgnoreCase(assigned.name())).findFirst().orElse(null);
            }
            if (selected == null) {
                selected = candidates.stream().filter(source -> source.local() != null
                        && source.local().directory().equals(installation.directory())).findFirst().orElse(null);
            }
        }
        var folders = inventory.installations().stream().filter(Installation::available).map(Installation::directory).toList();
        var request = CopyDialog.show(frame, reason, results.sources(), selected, results.local(), folders,
                results.unavailable(), this::previewCopy);
        if (request == null) {
            showSelection();
            return;
        }
        runCopy(request);
    }

    private ConfigurationCopy.Preview previewCopy(CopyDialog.Selection selection) throws IOException {
        var source = selection.source();
        if (source.local() != null) {
            return configurationCopy.preview(source.local(), selection.destination(), selection.categories());
        }
        var files = remoteCopies.preview(source.peer(), new ExportRequest(source.remote().id(), selection.categories()));
        return configurationCopy.previewFromPeer(files, selection.destination(), selection.categories());
    }

    private void runCopy(CopyDialog.Request request) {
        setBusy(true);
        status.setText("Copying character configuration…");
        new SwingWorker<ConfigurationCopy.Result, Void>() {
            @Override
            protected ConfigurationCopy.Result doInBackground() throws IOException {
                var selection = request.selection();
                var source = selection.source();
                if (source.local() != null) {
                    return configurationCopy.copy(source.local(), selection.destination(), selection.categories(), request.preview());
                }
                var bundle = remoteCopies.download(source.peer(), new ExportRequest(source.remote().id(), selection.categories()));
                return configurationCopy.copyFromPeer(bundle, selection.destination(), selection.categories(), request.preview());
            }

            @Override
            protected void done() {
                try {
                    showCopyResult(get());
                    scan(null);
                } catch (ExecutionException e) {
                    log.warn("Could not copy character configuration", e.getCause());
                    status.setText("Could not copy character configuration.");
                    JOptionPane.showMessageDialog(frame, e.getCause().getMessage(), "Copy Failed",
                            JOptionPane.ERROR_MESSAGE);
                    setBusy(false);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("Copy was interrupted.");
                    setBusy(false);
                }
            }
        }.execute();
    }

    private void showCopyResult(ConfigurationCopy.Result result) {
        var summary = new StringBuilder().append(result.copiedFiles()).append(" files copied.");
        if (!result.missingCategories().isEmpty()) {
            var missing = result.missingCategories().stream().map(ConfigurationCopy.Category::label).toList();
            summary.append("\nSource files unavailable for ").append(String.join(", ", missing)).append('.');
        }
        if (result.backupDirectory() != null) {
            summary.append("\nBackup folder\n").append(result.backupDirectory());
        }
        JOptionPane.showMessageDialog(frame, summary.toString(), "Copy Complete", JOptionPane.INFORMATION_MESSAGE);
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
                    detectedHostname = MachineHostname.detect();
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
        updateCharacterActions();
    }

    private void updateCharacterActions() {
        boolean selected = !busy && table.getSelectedRow() >= 0;
        setSource.setEnabled(selected);
        var installation = (Installation) installations.getSelectedItem();
        copy.setEnabled(!busy && installation != null && installation.available());
    }

    private record CopySources(List<CopyDialog.Source> sources, List<Choice> local, List<String> unavailable) {}

    private record PeerSources(PeerDiscovery.Peer peer, List<ConfigurationCopy.ExportChoice> choices) {}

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
