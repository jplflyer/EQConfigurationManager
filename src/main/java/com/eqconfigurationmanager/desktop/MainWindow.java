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
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;

import com.eqconfigurationmanager.discovery.MachineHostname;
import com.eqconfigurationmanager.discovery.PeerDiscovery;
import com.eqconfigurationmanager.everquest.ConfigurationCopy;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.Choice;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportRequest;
import com.eqconfigurationmanager.everquest.EverQuestCatalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Catalog;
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
    private Catalog current = new Catalog(List.of());
    private CharacterTree characters;
    private PeerInventory peerInventory = new PeerInventory(List.of(), List.of(), List.of());
    private SwingWorker<PeerInventory, Void> peerWorker;
    private Timer peerRefresh;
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
            peerRefresh = new Timer(15_000, event -> refreshPeerInventory());
            peerRefresh.start();
            log.info("Desktop window is ready");
        });
    }

    private JPanel createContent() {
        addFolder = new JButton("Add Folder…");
        addFolder.addActionListener(event -> chooseFolder());
        refresh = new JButton("Refresh");
        refresh.addActionListener(event -> scan(null));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        actions.add(addFolder);
        actions.add(refresh);
        JPanel toolbar = new JPanel(new BorderLayout(8, 0));
        toolbar.add(actions, BorderLayout.EAST);

        characters = new CharacterTree();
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
        characters.addTreeSelectionListener(event -> updateCharacterActions());
        JPanel settings = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        settings.add(manageServers);
        settings.add(machineName);
        settings.add(setSource);
        settings.add(copy);
        JButton peers = new JButton("Peers…");
        peers.addActionListener(event -> {
            PeersDialog.show(frame, discovery, remoteCopies);
            refreshPeerInventory();
        });
        settings.add(peers);
        JPanel footer = new JPanel(new BorderLayout(0, 6));
        footer.add(settings, BorderLayout.NORTH);
        footer.add(status, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(toolbar, BorderLayout.NORTH);
        content.add(new JScrollPane(characters), BorderLayout.CENTER);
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
        update("Scanning EverQuest folders…",
                folderToAdd == null ? catalog::refresh : () -> catalog.add(folderToAdd));
    }

    private void manageServers() {
        JPanel choices = new JPanel();
        choices.setLayout(new BoxLayout(choices, BoxLayout.PAGE_AXIS));
        List<JCheckBox> boxes = new ArrayList<>();
        for (Server server : knownServers()) {
            JCheckBox box = new JCheckBox(server.name(), server.managed());
            choices.add(box);
            boxes.add(box);
        }
        JScrollPane scroll = new JScrollPane(choices);
        scroll.setPreferredSize(new Dimension(260, 180));
        if (JOptionPane.showConfirmDialog(frame, scroll, "Managed Servers", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            List<Server> servers = boxes.stream().map(box -> new Server(box.getText(), box.isSelected())).toList();
            update("Saving server settings…", () -> catalog.setManagedServers(servers));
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
            update("Saving machine name…", () -> catalog.setMachineName(name));
        }
    }

    private void editSource() {
        var selected = characters.selectedCharacter();
        if (selected == null) {
            return;
        }
        var character = selected.character();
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
        update("Saving character source…", () -> catalog.setCharacterSource(character, source));
    }

    private void copy(CopyDialog.Reason reason) {
        var selection = characters.selectedCharacter();
        Catalog inventory = current;
        cancelPeerRefresh();
        setBusy(true);
        status.setText("Looking up copy sources…");
        new SwingWorker<PeerInventory, Void>() {
            @Override
            protected PeerInventory doInBackground() throws InterruptedException, ExecutionException {
                return loadPeerInventory();
            }

            @Override
            protected void done() {
                if (!frame.isDisplayable()) {
                    return;
                }
                try {
                    peerInventory = get();
                    setBusy(false);
                    showInventory();
                    openCopyDialog(reason, selection, inventory);
                } catch (ExecutionException e) {
                    setBusy(false);
                    log.warn("Could not load copy sources", e.getCause());
                    status.setText("Could not load copy sources.");
                } catch (InterruptedException e) {
                    setBusy(false);
                    Thread.currentThread().interrupt();
                    status.setText("Copy source lookup was interrupted.");
                }
            }
        }.execute();
    }

    private void refreshPeerInventory() {
        if (busy || peerWorker != null || !frame.isDisplayable()) {
            return;
        }
        peerWorker = new SwingWorker<>() {
            @Override
            protected PeerInventory doInBackground() throws InterruptedException, ExecutionException {
                return loadPeerInventory();
            }

            @Override
            protected void done() {
                if (peerWorker != this) {
                    return;
                }
                peerWorker = null;
                try {
                    peerInventory = get();
                    showInventory();
                } catch (ExecutionException e) {
                    log.warn("Could not load peer inventories", e.getCause());
                    if (!busy) {
                        status.setText("Could not load peer inventories.");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        peerWorker.execute();
    }

    private void cancelPeerRefresh() {
        if (peerWorker != null) {
            peerWorker.cancel(true);
            peerWorker = null;
        }
    }

    private PeerInventory loadPeerInventory() throws InterruptedException, ExecutionException {
        var sources = new ArrayList<CopyDialog.Source>();
        var unavailable = new ArrayList<String>();
        var restricted = new ArrayList<String>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var queries = discovery.snapshot().stream().filter(PeerDiscovery.Peer::online)
                    .map(peer -> workers.submit(() -> {
                        try {
                            return new PeerSources(peer, remoteCopies.choices(peer), false);
                        } catch (RemoteCopies.AccessDenied e) {
                            return new PeerSources(peer, List.of(), true);
                        } catch (IOException | JacksonException e) {
                            log.debug("Could not load copy sources from {}", peer.name(), e);
                            return new PeerSources(peer, null, false);
                        }
                    })).toList();
            for (var query : queries) {
                var result = query.get();
                if (result.choices() == null) {
                    unavailable.add(result.peer().name());
                } else if (result.restricted()) {
                    restricted.add(result.peer().name());
                } else {
                    for (var choice : result.choices()) {
                        sources.add(new CopyDialog.Source(null, result.peer(), choice));
                    }
                }
            }
        }
        return new PeerInventory(List.copyOf(sources), List.copyOf(unavailable), List.copyOf(restricted));
    }

    private void openCopyDialog(CopyDialog.Reason reason, CharacterTree.Selection selection, Catalog inventory) {
        var local = ConfigurationCopy.choices(inventory);
        var sources = new ArrayList<CopyDialog.Source>();
        local.forEach(choice -> sources.add(new CopyDialog.Source(choice, null, null)));
        peerInventory.sources().stream().filter(source -> inventory.isManaged(source.persona().server()))
                .forEach(sources::add);
        if (sources.isEmpty()) {
            JOptionPane.showMessageDialog(frame, "Add a local copy source or allow this machine to copy in Peers on the source PC.");
            return;
        }

        var selected = selectCopySource(reason, selection, inventory, sources);
        var folders = inventory.installations().stream().filter(Installation::available).map(Installation::directory).toList();
        var request = CopyDialog.show(frame, reason, sources, selected, local, folders,
                peerInventory.unavailable(), this::previewCopy);
        if (request != null) {
            runCopy(request);
        }
    }

    private static CopyDialog.Source selectCopySource(CopyDialog.Reason reason, CharacterTree.Selection selection,
            Catalog inventory, List<CopyDialog.Source> sources) {
        if (selection == null) {
            return null;
        }
        var candidates = sources.stream().filter(source -> source.persona().matches(selection.persona())).toList();
        if (selection.location() != null) {
            String selected = CharacterTree.sourceKey(selection.location());
            return candidates.stream().filter(source -> CharacterTree.sourceKey(source).equals(selected))
                    .findFirst().orElse(null);
        }
        var assigned = inventory.sourceFor(selection.character());
        if (reason == CopyDialog.Reason.OTHER_MACHINE && assigned != null && !assigned.local()) {
            for (var source : candidates) {
                if (source.peer() != null && source.peer().name().equalsIgnoreCase(assigned.name())) {
                    return source;
                }
            }
        }
        return candidates.isEmpty() ? null : candidates.getFirst();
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

    private void update(String message, CatalogTask task) {
        boolean firstLoad = offerMachineName;
        setBusy(true);
        status.setText(message);
        new SwingWorker<Catalog, Void>() {
            private String detectedHostname;

            @Override
            protected Catalog doInBackground() throws IOException {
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
                    setBusy(false);
                    showInventory();
                    refreshPeerInventory();
                } catch (ExecutionException e) {
                    setBusy(false);
                    log.warn("Could not update the EverQuest catalog", e.getCause());
                    status.setText("Could not update the EverQuest catalog. See the application log.");
                } catch (InterruptedException e) {
                    setBusy(false);
                    Thread.currentThread().interrupt();
                    status.setText("EverQuest catalog update was interrupted.");
                }
            }
        }.execute();
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        refresh.setEnabled(!busy);
        addFolder.setEnabled(!busy);
        machineName.setEnabled(!busy);
        updateCharacterActions();
    }

    private void updateCharacterActions() {
        setSource.setEnabled(!busy && characters.selectedCharacter() != null);
        manageServers.setEnabled(!busy && !knownServers().isEmpty());
        copy.setEnabled(!busy && characters.hasCharacters() && current.installations().stream().anyMatch(Installation::available));
    }

    private List<Server> knownServers() {
        var servers = new TreeMap<String, Server>();
        current.servers().forEach(server -> servers.put(server.name(), server));
        for (var source : peerInventory.sources()) {
            String server = source.persona().server();
            servers.putIfAbsent(server, new Server(server, true));
        }
        return List.copyOf(servers.values());
    }

    private void showInventory() {
        characters.showInventory(current, peerInventory.sources());
        updateCharacterActions();
        if (busy) {
            return;
        }
        if (!peerInventory.unavailable().isEmpty()) {
            status.setText("Could not load characters from " + String.join(", ", peerInventory.unavailable()) + ".");
        } else if (current.installations().stream().noneMatch(Installation::available)) {
            status.setText("Choose Add Folder to register a local EverQuest installation.");
        } else if (!peerInventory.restricted().isEmpty()) {
            status.setText("Copy access needed to show characters from " + String.join(", ", peerInventory.restricted()) + ".");
        } else if (!characters.hasCharacters()) {
            status.setText("No characters found in local folders or on peers that allow copying.");
        } else {
            status.setText(" ");
        }
    }

    private record PeerInventory(List<CopyDialog.Source> sources, List<String> unavailable, List<String> restricted) {}

    private record PeerSources(PeerDiscovery.Peer peer, List<ConfigurationCopy.ExportChoice> choices, boolean restricted) {}

    @FunctionalInterface
    private interface CatalogTask {
        Catalog run() throws IOException;
    }

    @PreDestroy
    void dispose() {
        SwingUtilities.invokeLater(() -> {
            if (peerRefresh != null) {
                peerRefresh.stop();
            }
            cancelPeerRefresh();
            if (frame != null) {
                frame.dispose();
            }
        });
    }
}
