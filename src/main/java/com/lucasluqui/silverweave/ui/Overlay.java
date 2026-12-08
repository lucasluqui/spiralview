package com.lucasluqui.silverweave.ui;

import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsDevice;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.Window;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.lwjgl.opengl.GL11;

import com.threerings.opengl.gui.Image;
import com.threerings.opengl.renderer.Renderer;
import com.threerings.opengl.renderer.Texture2D;

import static com.lucasluqui.silverweave.Log.log;

/**
 * A rounded panel floating over the 3D view. The panel is drawn into the view
 * by its {@link ViewOverlays} layer.
 */
public class Overlay
{
  /**
   * Where an overlay sits over the view.
   */
  public enum Anchor
  {
    TOP_LEFT, TOP_CENTER, BOTTOM_CENTER
  }

  /**
   * Creates an overlay over the view of the given layer.
   *
   * @param radius the corner radius of the panel, or 0 for a pill (fully rounded ends).
   */
  public Overlay (ViewOverlays layer, Anchor anchor, JComponent content, int radius)
  {
    this(layer, anchor, content, radius, PANEL_LEVEL);
  }

  protected Overlay (ViewOverlays layer, Anchor anchor, JComponent content, int radius, int level)
  {
    _layer = layer;
    _anchor = anchor;
    _radius = radius;
    _level = level;

    _surface = new JPanel(new BorderLayout()) {
      @Override protected void paintComponent (Graphics g) {
        Graphics2D g2 = Theme.smooth(g);
        RoundRectangle2D shape = panelShape(0.5f, 1f);
        g2.setColor(Theme.OVERLAY);
        g2.fill(shape);
        g2.setColor(Theme.BORDER);
        g2.draw(shape);
        g2.dispose();
      }
    };
    _surface.setOpaque(false);
    _surface.setBorder(BorderFactory.createEmptyBorder(MARGIN, MARGIN, MARGIN, MARGIN));
    // (how the layer finds the panel a component is in)
    _surface.putClientProperty(Overlay.class, this);
    content.setOpaque(false);
    _surface.add(content, BorderLayout.CENTER);
    pack();
    layer.add(this);
  }

  public void show ()
  {
    _visible = true;
    invalidate();
  }

  public void hide ()
  {
    if (_visible) {
      _visible = false;
      _layer.hidden(this);
    }
  }

  public boolean isShowing ()
  {
    return _visible;
  }

  /**
   * Returns the height the overlay takes over the view, transparent margin included.
   */
  public int getHeight ()
  {
    return _surface.getHeight();
  }

  /**
   * Stacks this overlay on top of another at the same edge of the view.
   */
  public void stackOn (Overlay below)
  {
    _below = below;
  }

  /**
   * Resizes the overlay to fit its contents, after they change.
   */
  public void pack ()
  {
    _surface.setSize(_surface.getPreferredSize());
    invalidate();
  }

  /**
   * Notes that the panel's contents changed, so that it's painted again for the next frame.
   */
  public void invalidate ()
  {
    _dirty = true;
  }

  /**
   * Returns whether windows can have see-through parts, which on Linux takes a compositing
   * window manager. (For the windows that still float over the view, like the item search.)
   */
  public static boolean isTranslucencySupported (Window owner)
  {
    GraphicsDevice device = owner.getGraphicsConfiguration().getDevice();
    boolean supported = device.isWindowTranslucencySupported(
      GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT);
    if (!_reported) {
      _reported = true;
      log.info("Window translucency.", "translucent", supported, "shaped",
        device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT));
    }
    return supported;
  }

  /**
   * Cuts a window down to the given shape, for systems without translucency, where the space
   * around a rounded panel would otherwise show as a solid block. The edges come out rougher, as
   * window shapes aren't smoothed. Does nothing if the system can't shape windows either.
   */
  public static void clip (Window window, Shape shape)
  {
    if (window.getGraphicsConfiguration().getDevice().isWindowTranslucencySupported(
        GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
      window.setShape(shape);
    }
  }

  /**
   * Returns the level the panel is drawn at.
   */
  protected int getLevel ()
  {
    return _level;
  }

  /**
   * Returns whether the panel takes the mouse (rather than letting it through to the scene).
   */
  protected boolean isInteractive ()
  {
    return true;
  }

  /**
   * Returns the component holding the panel's contents.
   */
  protected JComponent getSurface ()
  {
    return _surface;
  }

  /**
   * Returns where the panel's top left corner (transparent margin included) is over the view.
   */
  protected Point location ()
  {
    if (_position != null) {
      return _position;
    }
    int width = _surface.getWidth(), height = _surface.getHeight();
    int x = _anchor == Anchor.TOP_LEFT ? INSET : (_layer.getView().getWidth() - width) / 2;
    int y = _anchor == Anchor.BOTTOM_CENTER ?
      _layer.getView().getHeight() - height - INSET : INSET;
    if (_below != null) {
      // the two transparent margins count towards the space between them
      int offset = _below.getHeight() + STACK_GAP - MARGIN * 2;
      y += _anchor == Anchor.BOTTOM_CENTER ? -offset : offset;
    }
    return new Point(x, y);
  }

  /**
   * Checks whether a point of the view is on the panel itself (not its transparent margin).
   */
  protected boolean contains (int x, int y)
  {
    Point location = location();
    return panelShape(0f, 0f).contains(x - location.x, y - location.y);
  }

  /**
   * Returns the innermost component at a point of the view, or null if it's off the panel.
   */
  protected Component deepestAt (int x, int y)
  {
    Point location = location();
    return SwingUtilities.getDeepestComponentAt(_surface, x - location.x, y - location.y);
  }

  /**
   * Returns the component that gets the mouse events at a point of the view.
   */
  protected Component targetAt (int x, int y)
  {
    for (Component comp = deepestAt(x, y); comp != null && comp != _surface;
        comp = comp.getParent()) {
      if (comp.getMouseListeners().length > 0 || comp.getMouseMotionListeners().length > 0) {
        return comp;
      }
    }
    return null;
  }

  /**
   * Converts a point of the view to the coordinates of a component in the panel.
   */
  protected Point toComponent (Component comp, int x, int y)
  {
    Rectangle bounds = boundsOf(comp);
    return new Point(x - bounds.x, y - bounds.y);
  }

  /**
   * Returns the bounds of a component in the panel, in the coordinates of the view.
   */
  protected Rectangle boundsOf (Component comp)
  {
    Point location = location();
    int x = location.x, y = location.y;
    for (Component c = comp; c != null && c != _surface; c = c.getParent()) {
      x += c.getX();
      y += c.getY();
    }
    return new Rectangle(x, y, comp.getWidth(), comp.getHeight());
  }

  /**
   * Draws the panel over the view, first painting it again if it changed.
   *
   * @param scale the number of the view's pixels to a unit of the Swing coordinates.
   * @param viewHeight the height of the view in pixels.
   */
  protected void draw (Renderer renderer, float scale, int viewHeight)
  {
    if (_surface.getWidth() <= 0 || _surface.getHeight() <= 0) {
      return;
    }
    if (_dirty || _image == null || scale != _paintedScale) {
      paint(renderer, scale);
    }
    Point location = location();
    int x = Math.round(location.x * scale);
    // (the view's pixels go up from the bottom)
    int y = viewHeight - Math.round(location.y * scale) - _image.getHeight();
    _image.render(renderer, x, y, 1f);
  }

  /**
   * Paints the panel into its texture.
   */
  protected void paint (Renderer renderer, float scale)
  {
    layout(_surface);
    int width = (int)Math.ceil(_surface.getWidth() * scale);
    int height = (int)Math.ceil(_surface.getHeight() * scale);
    if (_buffer == null || _buffer.getWidth() != width || _buffer.getHeight() != height) {
      _buffer = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }
    Graphics2D g = _buffer.createGraphics();
    try {
      g.setComposite(AlphaComposite.Clear);
      g.fillRect(0, 0, width, height);
      g.setComposite(AlphaComposite.SrcOver);
      g.scale(scale, scale);
      _surface.paint(g);
    } catch (RuntimeException e) {
      log.warning("Failed to paint overlay.", e);
    } finally {
      g.dispose();
    }
    // (cleared after painting: whatever the painting itself asks to repaint is already in)
    _dirty = false;
    _paintedScale = scale;

    if (_texture == null) {
      _texture = new Texture2D(renderer);
      Image.configureTexture(_texture);
      // drawn pixel for pixel, so there's nothing to smooth
      _texture.setMinFilter(GL11.GL_NEAREST);
      _texture.setMagFilter(GL11.GL_NEAREST);
    }
    _texture.setImage(_buffer, true, false, false, false);
    _image = new Image(_texture, width, height);
  }

  /**
   * Lays out a component tree that isn't on screen.
   */
  protected static void layout (Component comp)
  {
    if (comp instanceof Container) {
      Container container = (Container)comp;
      container.doLayout();
      for (Component child : container.getComponents()) {
        layout(child);
      }
    }
  }

  /**
   * Returns the panel's shape within the surface.
   *
   * @param inset how far in from the transparent margin the shape starts.
   * @param shrink how much smaller than the area within the margin the shape is.
   */
  protected RoundRectangle2D panelShape (float inset, float shrink)
  {
    float w = _surface.getWidth() - MARGIN * 2 - shrink, h = _surface.getHeight() - MARGIN * 2 - shrink;
    float arc = _radius > 0 ? _radius * 2 : h;
    return new RoundRectangle2D.Float(MARGIN + inset, MARGIN + inset, w, h, arc, arc);
  }

  /**
   * A short message in a pill over the view, by a component in another panel: a tooltip or a
   * toast. The mouse goes through it.
   */
  protected static class Message extends Overlay
  {
    public Message (ViewOverlays layer, int level)
    {
      this(layer, level, new JLabel("", JLabel.CENTER));
    }

    /**
     * Shows a message centered above or below a part of the view.
     *
     * @param glyph a symbol shown before the message, or null.
     * @param duration how long the message stays up, in milliseconds, or 0 until hidden.
     */
    public void show (String text, Glyph glyph, Rectangle by, boolean below, int duration)
    {
      _label.setText(text);
      _label.setIcon(glyph == null ? null : glyph.icon(14, Theme.ACCENT));
      pack();
      int width = getSurface().getWidth(), height = getSurface().getHeight();
      int viewWidth = _layer.getView().getWidth();
      // within the view, as what it's about may sit right at its edge
      int x = by.x + (by.width - width) / 2;
      x = Math.max(GAP, Math.min(x, viewWidth - width - GAP));
      int y = below ? by.y + by.height + GAP - MARGIN : by.y - height - GAP + MARGIN;
      _position = new Point(x, y);
      show();
      if (_timer != null) {
        _timer.stop();
        _timer = null;
      }
      if (duration > 0) {
        _timer = new Timer(duration, e -> hide());
        _timer.setRepeats(false);
        _timer.start();
      }
    }

    protected Message (ViewOverlays layer, int level, JLabel label)
    {
      super(layer, Anchor.TOP_LEFT, label, 0, level);
      _label = label;
      boolean tooltip = level == TOOLTIP_LEVEL;
      label.setIconTextGap(8);
      label.setFont(Theme.font(tooltip ? 12f : 12.5f, Font.PLAIN));
      label.setForeground(Theme.TEXT);
      label.setBorder(tooltip ? BorderFactory.createEmptyBorder(5, 12, 5, 12) :
        BorderFactory.createEmptyBorder(8, 16, 8, 16));
    }

    @Override
    protected boolean isInteractive ()
    {
      return false;
    }

    protected final JLabel _label;
    protected Timer _timer;

    /** The space between a message and what it's about. */
    protected static final int GAP = 6;
  }

  /** The levels of the panels, the tooltips and the toasts: each drawn over the ones before. */
  protected static final int PANEL_LEVEL = 0, TOOLTIP_LEVEL = 1, TOAST_LEVEL = 2;

  /** The transparent space kept around the panel. */
  protected static final int MARGIN = 3;

  /** The distance between the overlay and the edges of the view. */
  protected static final int INSET = 18;

  /** The space between stacked overlays. */
  protected static final int STACK_GAP = 6;

  protected final ViewOverlays _layer;
  protected final Anchor _anchor;
  protected final int _radius, _level;
  protected final JPanel _surface;

  /** Where the panel was put, for those not anchored to an edge of the view. */
  protected Point _position;

  /** The overlay this one is stacked on, if any. */
  protected Overlay _below;

  protected boolean _visible;

  /** Whether the panel needs painting again. */
  protected boolean _dirty = true;

  /** The panel as last painted, the scale it was painted at, and its texture. */
  protected BufferedImage _buffer;
  protected float _paintedScale;
  protected Texture2D _texture;
  protected Image _image;

  /** Whether the system's translucency support has been logged. */
  protected static boolean _reported;
}
