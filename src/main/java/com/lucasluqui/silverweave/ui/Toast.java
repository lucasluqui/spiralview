package com.lucasluqui.silverweave.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.RoundRectangle2D;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * A short message that pops up over a component and goes away by itself.
 */
public final class Toast
{
  /**
   * Shows a message centered above a component.
   *
   * @param glyph a symbol shown before the message, or null.
   */
  public static void show (Component anchor, String message, Glyph glyph)
  {
    show(anchor, message, glyph, false);
  }

  /**
   * Shows a message centered above or below a component.
   *
   * @param glyph a symbol shown before the message, or null.
   * @param below whether the message goes below the component, as for those at the top of the
   * window.
   */
  public static void show (Component anchor, String message, Glyph glyph, boolean below)
  {
    // one at a time: a new message replaces the last
    dismiss();

    ViewOverlays layer = ViewOverlays.layerOf(anchor);
    if (layer != null) {
      layer.toast(anchor, message, glyph, below);
      return;
    }

    JRootPane root = SwingUtilities.getRootPane(anchor);
    if (root == null || !anchor.isShowing()) {
      return;
    }
    JLayeredPane layered = root.getLayeredPane();
    JPanel pill = createPill(message, glyph);
    Dimension size = pill.getPreferredSize();

    Rectangle bounds = SwingUtilities.convertRectangle(anchor.getParent(), anchor.getBounds(),
      layered);
    // keep within the window, as the anchor may sit right at its edge
    int x = bounds.x + (bounds.width - size.width) / 2;
    x = Math.max(GAP, Math.min(x, layered.getWidth() - size.width - GAP));
    int y = below ? bounds.y + bounds.height + GAP - MARGIN : bounds.y - size.height - GAP + MARGIN;
    Rectangle placed = new Rectangle(x, y, size.width, size.height);
    // and clear of the 3D views, which (being native) would cut it off
    for (ViewOverlays view : ViewOverlays.layersIn(SwingUtilities.getWindowAncestor(anchor))) {
      Component canvas = view.getView();
      if (!canvas.isShowing()) {
        continue;
      }
      Rectangle area = SwingUtilities.convertRectangle(canvas.getParent(), canvas.getBounds(),
        layered);
      if (placed.intersects(area)) {
        placed.x = bounds.getCenterX() >= area.getCenterX() ?
          area.x + area.width : area.x - placed.width;
      }
    }
    pill.setBounds(placed);
    layered.add(pill, JLayeredPane.POPUP_LAYER);
    layered.repaint(placed);
    _current = pill;

    Timer timer = new Timer(DURATION, e -> {
      if (_current == pill) {
        dismiss();
      }
    });
    timer.setRepeats(false);
    timer.start();
  }

  /**
   * Takes down the message shown in the window's layered pane, if any.
   */
  protected static void dismiss ()
  {
    if (_current == null) {
      return;
    }
    java.awt.Container parent = _current.getParent();
    if (parent != null) {
      Rectangle bounds = _current.getBounds();
      parent.remove(_current);
      parent.repaint(bounds.x, bounds.y, bounds.width, bounds.height);
    }
    _current = null;
  }

  /**
   * Creates the rounded message with its transparent margin.
   */
  protected static JPanel createPill (String message, Glyph glyph)
  {
    JPanel surface = new JPanel(new BorderLayout()) {
      @Override protected void paintComponent (Graphics g) {
        Graphics2D g2 = Theme.smooth(g);
        float w = getWidth() - MARGIN * 2 - 1, h = getHeight() - MARGIN * 2 - 1;
        RoundRectangle2D pill = new RoundRectangle2D.Float(MARGIN + 0.5f, MARGIN + 0.5f, w, h, h, h);
        g2.setColor(Theme.OVERLAY);
        g2.fill(pill);
        g2.setColor(Theme.BORDER);
        g2.draw(pill);
        g2.dispose();
      }
    };
    surface.setOpaque(false);
    surface.setBorder(BorderFactory.createEmptyBorder(MARGIN, MARGIN, MARGIN, MARGIN));
    JLabel label = new JLabel(message, glyph == null ? null : glyph.icon(14, Theme.ACCENT),
      JLabel.CENTER);
    label.setIconTextGap(8);
    label.setFont(Theme.font(12.5f, Font.PLAIN));
    label.setForeground(Theme.TEXT);
    label.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 16));
    surface.add(label, BorderLayout.CENTER);
    return surface;
  }

  /** How long a message stays up, in milliseconds. */
  protected static final int DURATION = 1800;

  /** The space between a message and the component it's about. */
  protected static final int GAP = 6;

  /** The transparent space kept around the message. */
  protected static final int MARGIN = 3;

  /** The message up in a window's layered pane, if any. */
  protected static JPanel _current;

  private Toast () { }
}
