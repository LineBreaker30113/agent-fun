package com.agentfun.ui;

import com.agentfun.api.Role;

import javax.swing.table.AbstractTableModel;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Every event received, plus the filtered list the table shows. Nothing is thrown away when
 * a kind is hidden, so showing it again brings back its earlier events too. Swing thread only.
 */
final class EventLog extends AbstractTableModel {

    record Row(LocalTime time, Role role, int step, EventKind kind, String summary, String detail) {
    }

    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String[] COLUMNS = {"Time", "Agent", "Step", "Kind", "Summary"};

    private final List<Row> all = new ArrayList<>();
    private final List<Row> visible = new ArrayList<>();
    private final EnumSet<EventKind> shownKinds = EnumSet.noneOf(EventKind.class);
    private final EnumSet<Role> shownRoles = EnumSet.allOf(Role.class);

    EventLog() {
        for (EventKind kind : EventKind.values()) {
            if (kind.shownByDefault()) {
                shownKinds.add(kind);
            }
        }
    }

    /** Returns true if the new row is visible under the current filter. */
    boolean add(Row row) {
        all.add(row);
        if (!isShown(row)) {
            return false;
        }
        visible.add(row);
        fireTableRowsInserted(visible.size() - 1, visible.size() - 1);
        return true;
    }

    boolean isKindShown(EventKind kind) {
        return shownKinds.contains(kind);
    }

    void setKindShown(EventKind kind, boolean shown) {
        if (shown) {
            shownKinds.add(kind);
        } else {
            shownKinds.remove(kind);
        }
        refilter();
    }

    void showOnly(Set<EventKind> kinds) {
        shownKinds.clear();
        shownKinds.addAll(kinds);
        refilter();
    }

    void setRoleShown(Role role, boolean shown) {
        if (shown) {
            shownRoles.add(role);
        } else {
            shownRoles.remove(role);
        }
        refilter();
    }

    void clear() {
        all.clear();
        visible.clear();
        fireTableDataChanged();
    }

    Row rowAt(int index) {
        return visible.get(index);
    }

    /** Position of this exact row in the table, or -1 when it is hidden. */
    int indexOf(Row row) {
        for (int i = 0; i < visible.size(); i++) {
            if (visible.get(i) == row) {
                return i;
            }
        }
        return -1;
    }

    private boolean isShown(Row row) {
        return shownKinds.contains(row.kind()) && shownRoles.contains(row.role());
    }

    private void refilter() {
        visible.clear();
        for (Row row : all) {
            if (isShown(row)) {
                visible.add(row);
            }
        }
        fireTableDataChanged();
    }

    @Override
    public int getRowCount() {
        return visible.size();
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
    public Object getValueAt(int rowIndex, int column) {
        Row row = visible.get(rowIndex);
        return switch (column) {
            case 0 -> row.time().format(TIME);
            case 1 -> row.role().displayName();
            case 2 -> row.step() > 0 ? String.valueOf(row.step()) : "";
            case 3 -> row.kind().label();
            default -> row.summary();
        };
    }
}
