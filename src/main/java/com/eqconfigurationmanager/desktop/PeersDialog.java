package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.eqconfigurationmanager.discovery.PeerDiscovery;
import com.eqconfigurationmanager.discovery.PeerDiscovery.Peer;
import com.eqconfigurationmanager.transfer.RemoteCopies;

final class PeersDialog {

    private final PeerDiscovery discovery;
    private final RemoteCopies copies;
    private final PeerTable model = new PeerTable();
    private final JTable table = new JTable(model);
    private final JLabel status = new JLabel(" ");
    private final JPanel content = new JPanel(new BorderLayout(0, 8));
    private final Map<UUID, Boolean> pendingPermissions = new HashMap<>();

    private PeersDialog(PeerDiscovery discovery, RemoteCopies copies) {
        this.discovery = discovery;
        this.copies = copies;
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        var renderer = new DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", true);
        table.setDefaultRenderer(Object.class, renderer);

        var rows = new JScrollPane(table);
        rows.setPreferredSize(new Dimension(680, 190));
        table.getColumnModel().getColumn(PeerTable.COPY_ACCESS).setPreferredWidth(155);
        content.add(rows, BorderLayout.CENTER);
        content.add(status, BorderLayout.SOUTH);
    }

    static void show(Component parent, PeerDiscovery discovery, RemoteCopies copies) {
        var dialog = new PeersDialog(discovery, copies);
        var timer = new Timer(1000, event -> dialog.refresh());
        dialog.refresh();
        timer.start();
        try {
            JOptionPane.showMessageDialog(parent, dialog.content, "LAN Peers", JOptionPane.PLAIN_MESSAGE);
        } finally {
            timer.stop();
        }
    }

    private void refresh() {
        var selected = model.peerAt(table.getSelectedRow());
        var snapshot = discovery.snapshot();
        model.update(snapshot);
        if (selected != null) {
            for (int row = 0; row < snapshot.size(); row++) {
                if (snapshot.get(row).id().equals(selected.id())) {
                    table.setRowSelectionInterval(row, row);
                    break;
                }
            }
        }
        status.setText(!pendingPermissions.isEmpty() ? "Saving copy access…" : switch (discovery.state()) {
            case DISABLED -> "Peer discovery is disabled.";
            case STARTING -> "Peer discovery is starting…";
            case UNAVAILABLE -> "Peer discovery is unavailable. See the application log.";
            case LISTENING -> snapshot.isEmpty() ? "Waiting for peers on the local network…" : " ";
        });
    }

    private void changeAccess(Peer peer, boolean allowed) {
        pendingPermissions.put(peer.id(), allowed);
        model.permissionChanged(peer.id());
        status.setText("Saving copy access…");
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws IOException {
                copies.setAllowed(peer, allowed);
                return null;
            }

            @Override
            protected void done() {
                pendingPermissions.remove(peer.id());
                refresh();
                model.permissionChanged(peer.id());
                try {
                    get();
                } catch (ExecutionException e) {
                    if (content.isShowing()) {
                        JOptionPane.showMessageDialog(content, e.getCause().getMessage(), "Copy Access",
                                JOptionPane.ERROR_MESSAGE);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private class PeerTable extends AbstractTableModel {

        private static final int COPY_ACCESS = 4;
        private static final String[] COLUMNS = {"Machine", "Address", "Discovery", "HTTP", "Can copy my configs"};
        private List<Peer> peers = List.of();
        private List<Boolean> allowed = List.of();

        void update(List<Peer> snapshot) {
            var permissions = snapshot.stream().map(peer -> copies.isAllowed(peer.id())).toList();
            if (!peers.equals(snapshot) || !allowed.equals(permissions)) {
                if (table.isEditing()) {
                    table.getCellEditor().cancelCellEditing();
                }
                peers = snapshot;
                allowed = permissions;
                fireTableDataChanged();
            }
        }

        void permissionChanged(UUID peerId) {
            for (int row = 0; row < peers.size(); row++) {
                if (peers.get(row).id().equals(peerId)) {
                    fireTableCellUpdated(row, COPY_ACCESS);
                    return;
                }
            }
        }

        Peer peerAt(int row) {
            return row < 0 || row >= peers.size() ? null : peers.get(row);
        }

        @Override
        public int getRowCount() {
            return peers.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == COPY_ACCESS ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            Peer peer = peers.get(row);
            return column == COPY_ACCESS && !pendingPermissions.containsKey(peer.id())
                    && (peer.online() || allowed.get(row));
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            if (value instanceof Boolean enabled && isCellEditable(row, column) && !enabled.equals(allowed.get(row))) {
                changeAccess(peers.get(row), enabled);
            }
        }

        @Override
        public Object getValueAt(int row, int column) {
            Peer peer = peers.get(row);
            return switch (column) {
                case 0 -> peer.name();
                case 1 -> peer.address();
                case 2 -> peer.online() ? "Online" : "Offline";
                case 3 -> peer.online() ? switch (peer.httpStatus()) {
                    case NOT_CHECKED -> "Pending";
                    case CHECKING -> "Checking";
                    case REACHABLE -> "Reachable";
                    case UNREACHABLE -> "Unavailable";
                } : " ";
                case COPY_ACCESS -> pendingPermissions.getOrDefault(peer.id(), allowed.get(row));
                default -> throw new IndexOutOfBoundsException(column);
            };
        }
    }
}
