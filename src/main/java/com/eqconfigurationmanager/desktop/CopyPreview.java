package com.eqconfigurationmanager.desktop;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.eqconfigurationmanager.everquest.ConfigurationCopy.Category;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.FileDescription;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.FileStamp;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.Preview;
import com.eqconfigurationmanager.everquest.ConfigurationCopy.PreviewFile;

final class CopyPreview extends JPanel {

    private static final Color WARNING = new Color(173, 24, 36);
    private final JButton copy;
    private final CopyDialog.PreviewLoader loader;
    private final PreviewTable model = new PreviewTable();
    private final JLabel warning = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final Timer debounce;
    private CopyDialog.Selection selection;
    private CopyDialog.Request ready;
    private SwingWorker<Preview, Void> pending;

    CopyPreview(JButton copy, CopyDialog.PreviewLoader loader) {
        super(new BorderLayout(0, 6));
        this.copy = copy;
        this.loader = loader;
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        table.setRowHeight(Math.max(table.getRowHeight(), 26));
        table.getAccessibleContext().setAccessibleName("Files to copy");

        var text = new DefaultTableCellRenderer();
        text.putClientProperty("html.disable", true);
        table.setDefaultRenderer(Object.class, text);
        table.getColumnModel().getColumn(5).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                    boolean focused, int row, int column) {
                var cell = super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                if ("OVERWRITE".equals(value)) {
                    cell.setForeground(WARNING);
                    cell.setBackground(new Color(255, 230, 233));
                    cell.setFont(table.getFont().deriveFont(Font.BOLD));
                }
                return cell;
            }
        });
        int[] widths = {190, 190, 202, 145, 145, 100};
        for (int column = 0; column < widths.length; column++) {
            table.getColumnModel().getColumn(column).setPreferredWidth(widths[column]);
        }
        var rows = new JScrollPane(table);
        rows.setPreferredSize(new Dimension(980, 200));

        warning.setForeground(WARNING);
        warning.setFont(warning.getFont().deriveFont(Font.BOLD, warning.getFont().getSize2D() + 3));
        status.putClientProperty("html.disable", true);
        add(warning, BorderLayout.NORTH);
        add(rows, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        debounce = new Timer(170, event -> load());
        debounce.setRepeats(false);
    }

    void clear(String message) {
        debounce.stop();
        if (pending != null) {
            pending.cancel(true);
            pending = null;
        }
        selection = null;
        ready = null;
        model.update(List.of());
        warning.setText(" ");
        status.setText(message);
        copy.setEnabled(false);
    }

    void refresh(CopyDialog.Selection selected) {
        if (selected.equals(selection)) {
            return;
        }
        clear("Checking files…");
        selection = selected;
        debounce.restart();
    }

    CopyDialog.Request request() {
        return ready;
    }

    private void load() {
        var requested = selection;
        pending = new SwingWorker<>() {
            @Override
            protected Preview doInBackground() throws Exception {
                return loader.load(requested);
            }

            @Override
            protected void done() {
                if (pending != this || isCancelled()) {
                    return;
                }
                pending = null;
                try {
                    Preview preview = get();
                    showPreview(preview);
                    if (!preview.files().isEmpty()) {
                        ready = new CopyDialog.Request(requested, preview);
                        copy.setEnabled(true);
                    }
                } catch (ExecutionException e) {
                    status.setText("Could not preview the files. " + e.getCause().getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("The file preview was interrupted.");
                }
            }
        };
        pending.execute();
    }

    private void showPreview(Preview preview) {
        model.update(preview.files());
        long overwrites = preview.files().stream().filter(file -> file.destinationStamp() != null).count();
        if (overwrites > 0) {
            warning.setText(overwrites == 1 ? "1 FILE WILL BE OVERWRITTEN" : overwrites + " FILES WILL BE OVERWRITTEN");
        }
        var message = new StringBuilder(preview.files().isEmpty() ? "No files to copy." : "Times shown in local time.");
        if (preview.unchanged() > 0) {
            message.append(" Skipping ").append(preview.unchanged()).append(" identical files.");
        }
        if (!preview.missingCategories().isEmpty()) {
            var labels = preview.missingCategories().stream().map(Category::label).toList();
            message.append(" No source files for ").append(String.join(", ", labels)).append('.');
        }
        status.setText(message.toString());
    }

    private static class PreviewTable extends AbstractTableModel {
        private static final String[] COLUMNS = {"Source file", "Destination file", "Contents", "Source updated",
                "Destination updated", "Action"};
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.systemDefault());
        private List<PreviewFile> files = List.of();

        void update(List<PreviewFile> updated) {
            files = updated;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return files.size();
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
            PreviewFile file = files.get(row);
            return switch (column) {
                case 0 -> file.source().filename();
                case 1 -> file.destinationName();
                case 2 -> describe(file.source());
                case 3 -> displayTime(file.source().stamp());
                case 4 -> displayTime(file.destinationStamp());
                case 5 -> file.destinationStamp() == null ? "New file" : "OVERWRITE";
                default -> throw new IndexOutOfBoundsException(column);
            };
        }

        private static String displayTime(FileStamp stamp) {
            return stamp == null ? "—" : TIME.format(Instant.ofEpochMilli(stamp.updatedMillis()));
        }

        private static String describe(FileDescription file) {
            return switch (file.category()) {
                case UI -> "UI layout and window settings";
                case HOTKEYS -> "Hotkeys and character settings";
                case LOOT -> switch (file.variant().toLowerCase(Locale.ROOT)) {
                    case "an" -> "Advanced Loot · Always Need";
                    case "ag" -> "Advanced Loot · Always Greed";
                    case "nvr" -> "Advanced Loot · Never Loot";
                    default -> "Advanced Loot filters";
                };
            };
        }
    }
}
