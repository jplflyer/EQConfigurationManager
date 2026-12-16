package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.util.List;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.eqconfigurationmanager.discovery.PeerDiscovery;
import com.eqconfigurationmanager.discovery.PeerDiscovery.Peer;

final class PeersDialog {

    private PeersDialog() {}

    static void show(Component parent, PeerDiscovery discovery) {
        var model = new PeerTable();
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        var renderer = new DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", true);
        table.setDefaultRenderer(Object.class, renderer);
        JScrollPane rows = new JScrollPane(table);
        rows.setPreferredSize(new Dimension(510, 190));
        JLabel status = new JLabel(" ");
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.add(rows, BorderLayout.CENTER);
        content.add(status, BorderLayout.SOUTH);

        Runnable refresh = () -> {
            List<Peer> snapshot = discovery.snapshot();
            model.update(snapshot);
            status.setText(switch (discovery.state()) {
                case DISABLED -> "Peer discovery is disabled.";
                case STARTING -> "Peer discovery is starting…";
                case UNAVAILABLE -> "Peer discovery is unavailable. See the application log.";
                case LISTENING -> snapshot.isEmpty() ? "Waiting for peers on the local network…" : " ";
            });
        };

        Timer timer = new Timer(1000, event -> refresh.run());
        refresh.run();
        timer.start();
        try {
            JOptionPane.showMessageDialog(parent, content, "LAN Peers", JOptionPane.PLAIN_MESSAGE);
        } finally {
            timer.stop();
        }
    }

    private static class PeerTable extends AbstractTableModel {

        private static final String[] COLUMNS = {"Machine", "Address", "Discovery", "HTTP"};
        private List<Peer> peers = List.of();

        void update(List<Peer> snapshot) {
            if (!peers.equals(snapshot)) {
                peers = snapshot;
                fireTableDataChanged();
            }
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
                default -> throw new IndexOutOfBoundsException(column);
            };
        }
    }
}
