package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.nio.file.Path;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import javax.swing.JCheckBox;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import com.eqconfigurationmanager.everquest.ConfigurationCopy.Category;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.Choice;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.ExportChoice;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.Preview;
import com.eqconfigurationmanager.everquest.CharacterPersona;
import com.eqconfigurationmanager.discovery.PeerDiscovery.Peer;

final class CopyDialog {

    private CopyDialog() {}

    static Request show(Component parent, Reason reason, List<Source> sources, Source selected,
            List<Choice> destinations, List<String> folders, List<String> unavailable, PreviewLoader loadPreview) {
        boolean multipleFolders = folders.size() > 1;
        var from = new JComboBox<>(sources.stream().map(source -> new SourceEntry(source, multipleFolders))
                .toArray(SourceEntry[]::new));
        var to = new JComboBox<DestinationEntry>();
        if (selected != null) {
            from.setSelectedItem(new SourceEntry(selected, multipleFolders));
        } else {
            from.setSelectedIndex(-1);
        }
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        from.setRenderer(renderer);
        to.setRenderer(renderer);
        Runnable updateDestinations = () -> {
            var source = (SourceEntry) from.getSelectedItem();
            var previous = (DestinationEntry) to.getSelectedItem();
            var updated = new ArrayList<>(destinations);
            if (source != null && (reason == Reason.OTHER_MACHINE || reason == Reason.RETURN)) {
                for (String folder : folders) {
                    if (destinations.stream().noneMatch(choice -> choice.directory().equals(folder)
                            && choice.persona().matches(source.source().persona()))) {
                        updated.add(new Choice(folder, source.source().persona(), true));
                    }
                }
            }
            var entries = updated.stream().map(choice -> new DestinationEntry(choice, multipleFolders)).toList();
            to.setModel(new DefaultComboBoxModel<>(entries.toArray(DestinationEntry[]::new)));
            to.setSelectedItem(previous != null && entries.contains(previous) ? previous : null);
        };
        updateDestinations.run();
        var panel = new JPanel(new GridBagLayout());
        var layout = new GridBagConstraints();
        layout.anchor = GridBagConstraints.LINE_START;
        layout.fill = GridBagConstraints.HORIZONTAL;
        layout.insets = new Insets(4, 4, 4, 4);
        addRow(panel, layout, 0, "Copying from", from);
        addRow(panel, layout, 1, "Copying to", to);

        layout.gridx = 0;
        layout.gridwidth = 2;
        var checkboxes = new ArrayList<JCheckBox>();
        for (Category category : Category.values()) {
            var box = new JCheckBox(category.label(), reason.defaults.contains(category));
            checkboxes.add(box);
            layout.gridy++;
            panel.add(box, layout);
        }
        layout.gridy++;
        panel.add(new JLabel("Log out of EverQuest on the destination before copying."), layout);
        if (!unavailable.isEmpty()) {
            layout.gridy++;
            panel.add(new JLabel("Some source machines did not respond."), layout);
        }

        var copy = new JButton("Copy");
        var cancel = new JButton("Cancel");
        var preview = new CopyPreview(copy, loadPreview);
        Runnable refreshPreview = () -> {
            var source = (SourceEntry) from.getSelectedItem();
            var destination = (DestinationEntry) to.getSelectedItem();
            var categories = EnumSet.noneOf(Category.class);
            for (Category category : Category.values()) {
                if (checkboxes.get(category.ordinal()).isSelected()) {
                    categories.add(category);
                }
            }
            if (source == null || destination == null || categories.isEmpty()) {
                preview.clear("Choose a source, a destination, and at least one category.");
            } else if (destination.choice().equals(source.source().local())) {
                preview.clear("Choose a different destination character, persona, or installation.");
            } else {
                preview.refresh(new Selection(source.source(), destination.choice(), Set.copyOf(categories)));
            }
        };
        from.addActionListener(event -> {
            updateDestinations.run();
            refreshPreview.run();
        });
        to.addActionListener(event -> refreshPreview.run());
        checkboxes.forEach(box -> box.addItemListener(event -> refreshPreview.run()));

        var actions = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        actions.add(cancel);
        actions.add(copy);
        var content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(javax.swing.BorderFactory.createEmptyBorder(12, 12, 12, 12));
        content.add(panel, BorderLayout.NORTH);
        content.add(preview, BorderLayout.CENTER);
        content.add(actions, BorderLayout.SOUTH);
        var dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), reason.label,
                java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(content);
        dialog.getRootPane().setDefaultButton(copy);

        var accepted = new java.util.concurrent.atomic.AtomicReference<Request>();
        cancel.addActionListener(event -> dialog.dispose());
        copy.addActionListener(event -> {
            Request request = preview.request();
            if (request != null) {
                accepted.set(request);
                dialog.dispose();
            }
        });
        refreshPreview.run();
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        try {
            dialog.setVisible(true);
        } finally {
            preview.clear(" ");
        }
        return accepted.get();
    }

    private static void addRow(JPanel panel, GridBagConstraints layout, int row, String text, Component field) {
        var label = new JLabel(text);
        label.setLabelFor(field);
        layout.gridy = row;
        layout.gridx = 0;
        layout.weightx = 0;
        panel.add(label, layout);
        layout.gridx = 1;
        layout.weightx = 1;
        panel.add(field, layout);
    }

    enum Reason {
        NEW_CHARACTER("New Character", EnumSet.allOf(Category.class)),
        NEW_PERSONA("New Persona", EnumSet.of(Category.UI, Category.HOTKEYS)),
        OTHER_MACHINE("Character on a Different Machine", EnumSet.allOf(Category.class)),
        RETURN("Switching Back to Normal Machine", EnumSet.noneOf(Category.class));

        final String label;
        private final Set<Category> defaults;

        Reason(String label, Set<Category> defaults) {
            this.label = label;
            this.defaults = defaults;
        }
    }

    @FunctionalInterface
    interface PreviewLoader {
        Preview load(Selection selection) throws IOException;
    }

    record Selection(Source source, Choice destination, Set<Category> categories) {}

    record Request(Selection selection, Preview preview) {}

    record Source(Choice local, Peer peer, ExportChoice remote) {
        CharacterPersona persona() {
            return local == null ? remote.persona() : local.persona();
        }
    }

    private record SourceEntry(Source source, boolean showFolder) {
        @Override
        public String toString() {
            if (source.local() != null) {
                return new DestinationEntry(source.local(), showFolder).toString() + " · This machine";
            }
            var persona = source.remote().persona();
            return persona.name() + " (" + persona.className() + ") · " + persona.server() + " · "
                    + source.peer().name() + " (" + source.peer().address() + ") · " + source.remote().folder();
        }
    }

    private record DestinationEntry(Choice choice, boolean showFolder) {
        @Override
        public String toString() {
            return choice.label() + (showFolder ? " · " + Path.of(choice.directory()) : "")
                    + (choice.createIfMissing() ? " · Create files" : "");
        }
    }
}
