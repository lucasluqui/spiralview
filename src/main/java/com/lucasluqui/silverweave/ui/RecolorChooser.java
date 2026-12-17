package com.lucasluqui.silverweave.ui;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.Scrollable;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import com.threerings.media.image.ColorPository;
import com.threerings.media.image.Colorization;

import com.lucasluqui.silverweave.item.CustomItems;

/**
 * A list of the colors a custom item can be recolored in, each a swatch followed by its name,
 * looking like the side panel's {@link ItemList}s (such as the one of personal colors).
 */
public class RecolorChooser extends JComponent
  implements Scrollable
{
  /**
   * A color to choose from.
   */
  public static final class Choice
  {
    /** The color's id, as in the {@code armor_primary} class it's defined in. */
    public final int id;

    /** The name the game's items give the color, else ours, else its code. */
    public final String name;

    /** The color's name in the color definitions (e.g. "gld"). */
    public final String code;

    public final Color primary, secondary;

    public Choice (int id, String name, String code, Color primary, Color secondary)
    {
      this.id = id;
      this.name = name;
      this.code = code;
      this.primary = primary;
      this.secondary = secondary;
    }

    /**
     * Returns the name with the code, or just the code if they're the same.
     */
    public String describe ()
    {
      return name.equals(code) ? code : name + " (" + code + ")";
    }
  }

  /**
   * Lists the colors custom items can be recolored in, in color id order: the ones defined in the
   * {@code armor_primary} class, each shown with its {@code armor_secondary} counterpart.
   *
   * @param names returns the name the game's items give a color, or null if they give none.
   */
  public static List<Choice> createChoices (ColorPository colors, IntFunction<String> names)
  {
    List<Choice> choices = new ArrayList<>();
    ColorPository.ClassRecord primary = colors == null ? null :
      colors.getClassRecord(CustomItems.ARMOR_PRIMARY);
    if (primary == null) {
      return choices;
    }
    List<ColorPository.ColorRecord> records = new ArrayList<>(primary.colors.values());
    records.sort(Comparator.comparingInt(a -> a.colorId));
    for (ColorPository.ColorRecord record : records) {
      Color main = record.getColorization().getColorizedRoot();
      Colorization second = colors.getColorization(CustomItems.ARMOR_SECONDARY, record.colorId);
      String name = names == null ? null : names.apply(record.colorId);
      if (name == null) {
        name = NAMES.getOrDefault(record.name, record.name);
      }
      choices.add(new Choice(record.colorId, name, record.name, main,
        second == null ? main : second.getColorizedRoot()));
    }
    return choices;
  }

  /**
   * Returns an icon showing a color's swatch, or an empty ring if the color is unknown.
   */
  public static Icon swatchIcon (Choice choice, int size)
  {
    return new Icon() {
      @Override public void paintIcon (java.awt.Component c, Graphics g, int x, int y) {
        Graphics2D g2 = Theme.smooth(g);
        if (choice != null) {
          paintSwatch(g2, choice, x, y, size);
        } else {
          g2.setColor(Theme.SIDE_DESCRIPTION);
          g2.setStroke(new BasicStroke(1.5f));
          g2.draw(new Ellipse2D.Float(x + 1, y + 1, size - 2, size - 2));
        }
        g2.dispose();
      }
      @Override public int getIconWidth () {
        return size;
      }
      @Override public int getIconHeight () {
        return size;
      }
    };
  }

  /**
   * Paints a color's swatch: a disc with the primary shade over its upper left half and the
   * secondary over the lower right.
   */
  public static void paintSwatch (Graphics2D g2, Choice choice, float x, float y, float size)
  {
    Ellipse2D.Float disc = new Ellipse2D.Float(x, y, size, size);
    g2.setColor(choice.secondary);
    g2.fill(disc);
    g2.setColor(choice.primary);
    g2.fill(new Arc2D.Float(disc.getBounds2D(), 45, 180, Arc2D.CHORD));
  }

  /**
   * @param visibleRows how many colors to show at once when scrolled.
   * @param onChoose notified with the id of a color the user clicks.
   */
  public RecolorChooser (int visibleRows, IntConsumer onChoose)
  {
    _visibleRows = visibleRows;
    _onChoose = onChoose;
    setFont(Theme.sideFont(10.5f, Font.BOLD));
    setOpaque(false);
    setFocusable(true);
    MouseAdapter mouse = new MouseAdapter() {
      @Override public void mousePressed (MouseEvent e) {
        requestFocusInWindow();
        int index = indexAt(e.getPoint());
        if (index >= 0) {
          _onChoose.accept(_choices.get(index).id);
        }
      }
      @Override public void mouseMoved (MouseEvent e) {
        setHover(indexAt(e.getPoint()));
      }
      @Override public void mouseExited (MouseEvent e) {
        setHover(-1);
      }
    };
    addMouseListener(mouse);
    addMouseMotionListener(mouse);
    addKeyListener(new KeyAdapter() {
      @Override public void keyPressed (KeyEvent e) {
        if (handleKey(e)) {
          e.consume();
        }
      }
    });

    _search = new JTextField();
    _search.putClientProperty("JTextField.showClearButton", true);
    _search.putClientProperty("JTextField.placeholderText", "Search colors...");
    _search.setFont(Theme.sideFont(10f, Font.PLAIN));
    Theme.sideField(_search);
    // a shade lighter than the fields elsewhere, to stand out from the card it's on
    _search.setBackground(Theme.SIDE_BACKGROUND);
    _search.getDocument().addDocumentListener(new DocumentListener() {
      @Override public void insertUpdate (DocumentEvent e) {
        refilter();
      }
      @Override public void removeUpdate (DocumentEvent e) {
        refilter();
      }
      @Override public void changedUpdate (DocumentEvent e) {
        refilter();
      }
    });
    // let the arrow keys drive the list while typing
    _search.addKeyListener(new KeyAdapter() {
      @Override public void keyPressed (KeyEvent e) {
        if (handleKey(e)) {
          e.consume();
        }
      }
    });
  }

  /**
   * Returns the field that searches the colors.
   */
  public JTextField getSearch ()
  {
    return _search;
  }

  /**
   * Creates the content of a side panel card.
   */
  public JPanel createPanel ()
  {
    JLabel label = new JLabel("Color");
    label.setFont(Theme.sideFont(10.5f, Font.BOLD));
    label.setForeground(Theme.SIDE_DESCRIPTION);
    label.setBorder(BorderFactory.createEmptyBorder(4, PAD, 0, 0));
    JPanel top = new JPanel(new BorderLayout(0, 6));
    top.setOpaque(false);
    top.add(label, BorderLayout.NORTH);
    top.add(_search, BorderLayout.CENTER);
    JPanel panel = new JPanel(new BorderLayout(0, 6));
    panel.setOpaque(false);
    panel.add(top, BorderLayout.NORTH);
    panel.add(createScrollPane(), BorderLayout.CENTER);
    return panel;
  }

  /**
   * Creates a scroll pane on a side panel card that holds this list.
   */
  protected JScrollPane createScrollPane ()
  {
    JScrollPane scroll = new JScrollPane(this, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
      JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    scroll.setBorder(BorderFactory.createEmptyBorder());
    scroll.setOpaque(false);
    scroll.getViewport().setOpaque(false);
    Theme.sideScroll(scroll, Theme.SIDE_CARD);
    return scroll;
  }

  public void setChoices (List<Choice> choices)
  {
    _all = new ArrayList<>(choices);
    refilter();
  }

  public List<Choice> getChoices ()
  {
    return _all;
  }

  /**
   * Marks the color with the given id as the chosen one, scrolling to it if it changed.
   */
  public void setSelected (int id)
  {
    if (id != _selected) {
      _selected = id;
      revealSelected();
      repaint();
    }
  }

  /**
   * Scrolls the chosen color into view.
   */
  public void revealSelected ()
  {
    int index = selectedIndex();
    if (index >= 0) {
      scrollRectToVisible(new Rectangle(0, index * ROW_HEIGHT, 1, ROW_HEIGHT));
    }
  }

  /**
   * Lists the colors matching the search text, the closest matches first.
   */
  protected void refilter ()
  {
    String query = Relevance.normalize(_search.getText());
    if (query.isEmpty()) {
      _choices = _all;
    } else {
      List<List<Choice>> tiers = Relevance.tiers();
      for (Choice choice : _all) {
        int tier = Relevance.rank(choice.name, choice.code, query);
        if (tier >= 0) {
          tiers.get(tier).add(choice);
        }
      }
      _choices = new ArrayList<>();
      tiers.forEach(_choices::addAll);
    }
    _hover = -1;
    revalidate();
    repaint();
    if (selectedIndex() >= 0) {
      revealSelected();
    } else {
      scrollRectToVisible(new Rectangle(0, 0, 1, 1));
    }
  }

  /**
   * Moves the choice to the previous or next color with the up and down keys.
   *
   * @return whether the key was one of them.
   */
  public boolean handleKey (KeyEvent event)
  {
    int step;
    switch (event.getKeyCode()) {
      case KeyEvent.VK_UP: step = -1; break;
      case KeyEvent.VK_DOWN: step = 1; break;
      default: return false;
    }
    int index = selectedIndex(), next = index < 0 ? 0 : index + step;
    if (next >= 0 && next < _choices.size()) {
      setSelected(_choices.get(next).id);
      _onChoose.accept(_selected);
    }
    return true;
  }

  @Override
  public Dimension getPreferredSize ()
  {
    FontMetrics metrics = getFontMetrics(getFont());
    int width = 0;
    // (all the colors count, so that the width stays the same while searching)
    for (Choice choice : _all) {
      width = Math.max(width, metrics.stringWidth(choice.describe()));
    }
    return new Dimension(PAD + SWATCH + PAD + width + PAD, _choices.size() * ROW_HEIGHT);
  }

  @Override
  public Dimension getPreferredScrollableViewportSize ()
  {
    Dimension size = getPreferredSize();
    return new Dimension(size.width + EXTRA_WIDTH, Math.min(_all.size(), _visibleRows) * ROW_HEIGHT);
  }

  @Override
  public int getScrollableUnitIncrement (Rectangle visible, int orientation, int direction)
  {
    return ROW_HEIGHT;
  }

  @Override
  public int getScrollableBlockIncrement (Rectangle visible, int orientation, int direction)
  {
    return Math.max(ROW_HEIGHT, visible.height - ROW_HEIGHT);
  }

  @Override
  public boolean getScrollableTracksViewportWidth ()
  {
    return true;
  }

  @Override
  public boolean getScrollableTracksViewportHeight ()
  {
    // fills what a short list leaves over
    return getParent() != null && getParent().getHeight() > getPreferredSize().height;
  }

  @Override
  protected void paintComponent (Graphics g)
  {
    Graphics2D g2 = Theme.smooth(g);
    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
      RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    g2.setFont(getFont());
    FontMetrics metrics = g2.getFontMetrics();
    if (_choices.isEmpty() && !_all.isEmpty()) {
      g2.setColor(Theme.SIDE_DESCRIPTION);
      g2.drawString("No matches", PAD,
        (ROW_HEIGHT - metrics.getHeight()) / 2 + metrics.getAscent());
    }
    for (int ii = 0; ii < _choices.size(); ii++) {
      Choice choice = _choices.get(ii);
      boolean selected = choice.id == _selected;
      int top = ii * ROW_HEIGHT;
      if (selected || ii == _hover) {
        g2.setColor(selected ? Theme.SIDE_SELECTION : Theme.SIDE_CARD_HOVER);
        g2.fillRoundRect(0, top + 1, getWidth(), ROW_HEIGHT - 2,
          ItemList.HIGHLIGHT_ARC, ItemList.HIGHLIGHT_ARC);
      }
      paintSwatch(g2, choice, PAD, top + (ROW_HEIGHT - SWATCH) / 2, SWATCH);
      g2.setColor(Theme.SIDE_TEXT);
      g2.drawString(choice.describe(), PAD + SWATCH + PAD,
        top + (ROW_HEIGHT - metrics.getHeight()) / 2 + metrics.getAscent());
    }
    g2.dispose();
  }

  /**
   * Returns the index of the chosen color, or -1.
   */
  protected int selectedIndex ()
  {
    for (int ii = 0; ii < _choices.size(); ii++) {
      if (_choices.get(ii).id == _selected) {
        return ii;
      }
    }
    return -1;
  }

  /**
   * Returns the index of the color whose row is under a point, or -1.
   */
  protected int indexAt (Point point)
  {
    int index = point.y < 0 ? -1 : point.y / ROW_HEIGHT;
    return index < _choices.size() ? index : -1;
  }

  protected void setHover (int index)
  {
    if (index != _hover) {
      _hover = index;
      setCursor(index < 0 ? null : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
      repaint();
    }
  }

  /** The size of the swatches and rows, and the space around the swatches and names. */
  protected static final int SWATCH = 24, ROW_HEIGHT = SWATCH + 8, PAD = 10;

  /** The room to spare for the widest name, where the list can choose its width. */
  protected static final int EXTRA_WIDTH = 40;

  /** Names for the colors the game doesn't name. */
  protected static final Map<String, String> NAMES = Map.ofEntries(
    Map.entry("sgr", "Sugarplum"),
    Map.entry("stb", "ShadowTech Blue"),
    Map.entry("stg", "ShadowTech Green"),
    Map.entry("sto", "ShadowTech Orange"),
    Map.entry("stp", "ShadowTech Pink"),
    Map.entry("sty", "ShadowTech Yellow"),
    Map.entry("stv", "ShadowTech Violet"),
    Map.entry("str", "ShadowTech Red"),
    Map.entry("stz", "ShadowTech Azure"),
    Map.entry("stb-alt", "ShadowTech Blue (Alt)"),
    Map.entry("stg-alt", "ShadowTech Green (Alt)"),
    Map.entry("sto-alt", "ShadowTech Orange (Alt)"),
    Map.entry("stp-alt", "ShadowTech Pink (Alt)"),
    Map.entry("sty-alt", "ShadowTech Yellow (Alt)"),
    Map.entry("stv-alt", "ShadowTech Violet (Alt)"),
    Map.entry("str-alt", "ShadowTech Red (Alt)"),
    Map.entry("stz-alt", "ShadowTech Azure (Alt)"),
    Map.entry("bee", "Honey"),
    Map.entry("wht", "White"),
    Map.entry("nvy", "Navy"),
    Map.entry("lky", "Lucky"),
    Map.entry("spr", "Spring"),
    Map.entry("ash", "Ash")
  );

  protected final int _visibleRows;
  protected final JTextField _search;
  protected final IntConsumer _onChoose;

  /** All the colors, and the ones listed (those matching the search). */
  protected List<Choice> _all = new ArrayList<>(), _choices = _all;

  protected int _selected = -1;
  protected int _hover = -1;
}
