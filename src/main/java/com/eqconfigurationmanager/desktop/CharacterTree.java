package com.eqconfigurationmanager.desktop;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;

import com.eqconfigurationmanager.everquest.CharacterPersona;
import com.eqconfigurationmanager.everquest.ConfigurationCopy;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Catalog;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.CharacterConfig;
import com.eqconfigurationmanager.everquest.EverQuestCatalog.Installation;

final class CharacterTree extends JTree {

    private static final Comparator<CharacterPersona> PERSONA_ORDER = Comparator
            .comparing(CharacterPersona::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(CharacterPersona::className, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(CharacterPersona::server);
    private static final Comparator<Location> LOCATION_ORDER = Comparator
            .comparing((Location location) -> location.source().local() == null)
            .thenComparing(Location::machine, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Location::folder, String.CASE_INSENSITIVE_ORDER);

    private Map<String, TreePath> paths = Map.of();
    private List<PersonaRow> displayed = List.of();

    CharacterTree() {
        super(new DefaultTreeModel(new DefaultMutableTreeNode()));
        setRootVisible(false);
        setShowsRootHandles(true);
        getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        getAccessibleContext().setAccessibleName("Characters and source machines");
        var renderer = new DefaultTreeCellRenderer();
        renderer.putClientProperty("html.disable", true);
        setCellRenderer(renderer);
    }

    void showInventory(Catalog inventory, List<CopyDialog.Source> peers) {
        List<PersonaRow> rows = group(inventory, peers);
        if (displayed.equals(rows)) {
            return;
        }

        String selected = getLastSelectedPathComponent() instanceof Node node ? node.key : null;
        Map<String, TreePath> previous = paths;
        var expanded = previous.entrySet().stream().filter(entry -> isExpanded(entry.getValue()))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        var updated = new LinkedHashMap<String, TreePath>();
        var root = new DefaultMutableTreeNode();
        for (PersonaRow row : rows) {
            var persona = row.persona();
            String key = persona.server() + "/" + persona.name().toLowerCase(Locale.ROOT) + "/" + persona.classCode();
            var personaNode = add(root, updated, key, row.label(), new Selection(persona, null));
            for (Location location : row.locations()) {
                add(personaNode, updated, key + "/" + sourceKey(location.source()), location.label(),
                        new Selection(persona, location.source()));
            }
        }
        displayed = rows;
        paths = updated;
        setModel(new DefaultTreeModel(root));
        for (var entry : paths.entrySet()) {
            if (expanded.contains(entry.getKey())) {
                expandPath(entry.getValue());
            }
        }
        if (selected != null && paths.containsKey(selected)) {
            setSelectionPath(paths.get(selected));
        }
    }

    boolean hasCharacters() {
        return !displayed.isEmpty();
    }

    Selection selectedCharacter() {
        return getLastSelectedPathComponent() instanceof Node node ? node.selection : null;
    }

    static String sourceKey(CopyDialog.Source source) {
        return source.local() == null ? source.peer().id() + "/" + source.remote().id()
                : source.local().directory();
    }

    private static Node add(DefaultMutableTreeNode parent, Map<String, TreePath> paths, String key, String label,
            Selection selection) {
        var child = new Node(key, label, selection);
        parent.add(child);
        paths.put(key, new TreePath(child.getPath()));
        return child;
    }

    private static List<PersonaRow> group(Catalog inventory, List<CopyDialog.Source> peers) {
        String localName = inventory.machineName() == null ? "This machine" : inventory.machineName() + " (this machine)";
        var installations = new HashMap<String, Installation>();
        inventory.installations().forEach(installation -> installations.put(installation.directory(), installation));
        Map<CharacterPersona, List<Location>> personas = new TreeMap<>(PERSONA_ORDER);
        for (var choice : ConfigurationCopy.choices(inventory, true)) {
            var installation = installations.get(choice.directory());
            var source = new CopyDialog.Source(choice, null, null);
            addLocation(personas, new Location(source, localName, Path.of(choice.directory()).toString(),
                    installation.available()));
        }
        for (var source : peers) {
            if (inventory.isManaged(source.persona().server())) {
                addLocation(personas, new Location(source, source.peer().name(), source.remote().folder(), true));
            }
        }

        var result = new ArrayList<PersonaRow>();
        for (var entry : personas.entrySet()) {
            var persona = entry.getKey();
            var character = new CharacterConfig(persona.server(), persona.name(), List.of());
            String primary = inventory.sourceFor(character) == null ? null : inventory.sourceLabel(character);
            var locations = entry.getValue().stream().sorted(LOCATION_ORDER).toList();
            result.add(new PersonaRow(persona, locations, primary));
        }
        return List.copyOf(result);
    }

    private static void addLocation(Map<CharacterPersona, List<Location>> personas, Location location) {
        personas.computeIfAbsent(location.source().persona(), ignored -> new ArrayList<>()).add(location);
    }

    record Selection(CharacterPersona persona, CopyDialog.Source location) {
        CharacterConfig character() {
            return new CharacterConfig(persona.server(), persona.name(), List.of());
        }
    }

    private record PersonaRow(CharacterPersona persona, List<Location> locations, String primary) {
        String label() {
            var machines = locations.stream().map(Location::machineLabel).distinct().toList();
            String summary = String.join(", ", machines.subList(0, Math.min(3, machines.size())));
            if (machines.size() > 3) {
                summary += " +" + (machines.size() - 3) + " more";
            }
            return persona.name() + " (" + persona.className() + ") · " + persona.server() + " · " + summary
                    + (primary == null ? "" : " · Preferred source " + primary);
        }
    }

    private record Location(CopyDialog.Source source, String machine, String folder, boolean available) {
        String machineLabel() {
            return machine + (available ? "" : " (folder unavailable)");
        }

        String label() {
            String address = source.peer() == null ? "" : " · " + source.peer().address();
            return machineLabel() + address + " · " + folder;
        }
    }

    private static final class Node extends DefaultMutableTreeNode {
        private final String key;
        private final Selection selection;

        Node(String key, String label, Selection selection) {
            super(label);
            this.key = key;
            this.selection = selection;
        }
    }
}
