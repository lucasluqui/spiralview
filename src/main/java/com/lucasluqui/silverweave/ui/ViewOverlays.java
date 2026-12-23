package com.lucasluqui.silverweave.ui;

import java.awt.Component;
import java.awt.Cursor;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.MouseInfo;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.RepaintManager;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import com.threerings.opengl.compositor.RenderQueue;
import com.threerings.opengl.renderer.Renderer;
import com.threerings.opengl.util.GlContext;
import com.threerings.opengl.util.SimpleOverlay;

/**
 * The panels floating over the 3D view drawn into the view itself.
 *
 * <p>The view is a native OpenGL canvas, which Swing can't draw over. Rather than floating the
 * panels in windows of their own (which screen recorders and streams of the application's window
 * leave out), their Swing components are kept off-screen.
 *
 * <p>Since the components are never on screen themselves, Swing doesn't repaint them; instead their
 * repaint and revalidate requests are caught on their way to the {@link RepaintManager}, and mark the
 * panel they're in to be painted again.
 */
public class ViewOverlays
{
  /**
   * Creates the layer of panels over a view.
   *
   * @param ctx the context whose renderer draws the view.
   * @param view the canvas the view is drawn in.
   */
  public ViewOverlays (GlContext ctx, Component view)
  {
    _ctx = ctx;
    _view = view;
    _renderable = new SimpleOverlay(ctx, RenderQueue.OVERLAY, PRIORITY) {
      @Override protected void draw () {
        // not in the offscreen renders the view may make of itself
        if (_ctx.getCompositor().getSubrenderDepth() == 0) {
          drawOverlays(_ctx.getRenderer());
        }
      }
    };
    installRepaintManager();

    MouseAdapter mouse = new MouseAdapter() {
      @Override public void mousePressed (MouseEvent e) {
        pressed(e);
      }
      @Override public void mouseReleased (MouseEvent e) {
        released(e);
      }
      @Override public void mouseClicked (MouseEvent e) {
        clicked(e);
      }
      @Override public void mouseMoved (MouseEvent e) {
        moved(e);
      }
      @Override public void mouseDragged (MouseEvent e) {
        dragged(e);
      }
      @Override public void mouseExited (MouseEvent e) {
        if (_grabOverlay == null) {
          setHover(null, null, e);
        }
      }
      @Override public void mouseWheelMoved (MouseWheelEvent e) {
        wheeled(e);
      }
    };
    view.addMouseListener(mouse);
    view.addMouseMotionListener(mouse);
    view.addMouseWheelListener(mouse);
    synchronized (LAYERS) {
      LAYERS.add(this);
    }
  }

  /**
   * Let go of the layer once its view is gone for good.
   */
  public void dispose ()
  {
    hideTooltip();
    synchronized (LAYERS) {
      LAYERS.remove(this);
    }
  }

  /**
   * Returns the canvas the panels are drawn over.
   */
  public Component getView ()
  {
    return _view;
  }

  /**
   * Queues the panels for drawing over the frame being made. Called by the view as it composites
   * each frame.
   */
  public void composite ()
  {
    _renderable.composite();
  }

  /**
   * Checks whether a mouse event over the view belongs to the panels rather than to the scene, in
   * which case whatever moves the camera (or plays the level) should leave it alone.
   */
  public boolean captures (MouseEvent event)
  {
    if (event.isConsumed()) {
      return true;
    }
    switch (event.getID()) {
      case MouseEvent.MOUSE_DRAGGED:
      case MouseEvent.MOUSE_RELEASED:
        return _grabOverlay != null;
      default:
        return _grabOverlay != null || overlayAt(event.getX(), event.getY()) != null;
    }
  }

  /**
   * Shows a short message centered above or below a component in one of the panels.
   */
  public void toast (Component anchor, String message, Glyph glyph, boolean below)
  {
    Overlay overlay = overlayOf(anchor);
    if (overlay == null) {
      return;
    }
    if (_toast == null) {
      _toast = new Overlay.Message(this, Overlay.TOAST_LEVEL);
    }
    Rectangle bounds = overlay.boundsOf(anchor);
    _toast.show(message, glyph, bounds, below, Toast.DURATION);
  }

  /**
   * Returns the layer whose panels hold a component, or null if it's in none.
   */
  public static ViewOverlays layerOf (Component comp)
  {
    Overlay overlay = findOverlay(comp);
    return overlay == null ? null : overlay._layer;
  }

  /**
   * Returns the layers over views in the given window.
   */
  public static List<ViewOverlays> layersIn (java.awt.Window window)
  {
    List<ViewOverlays> layers = new ArrayList<>();
    synchronized (LAYERS) {
      for (ViewOverlays layer : LAYERS) {
        if (SwingUtilities.getWindowAncestor(layer._view) == window) {
          layers.add(layer);
        }
      }
    }
    return layers;
  }

  /**
   * Checks whether the mouse pointer is over a component in one of the panels, for components
   * that need to recheck once a dialog they opened let go of the mouse.
   */
  public static boolean isPointerOver (Component comp)
  {
    Overlay overlay = findOverlay(comp);
    PointerInfo pointer = MouseInfo.getPointerInfo();
    if (overlay == null || pointer == null || !overlay._layer._view.isShowing() ||
        !overlay.isShowing()) {
      return false;
    }
    Point point = pointer.getLocation();
    SwingUtilities.convertPointFromScreen(point, overlay._layer._view);
    if (overlay._layer.overlayAt(point.x, point.y) != overlay) {
      return false;
    }
    Rectangle bounds = overlay.boundsOf(comp);
    return bounds.contains(point);
  }

  /**
   * Adds a panel, called by those created over this view.
   */
  protected void add (Overlay overlay)
  {
    _overlays.add(overlay);
  }

  /**
   * Notes that a panel was hidden, so that the pointer can no longer be over it.
   */
  protected void hidden (Overlay overlay)
  {
    if (_hoverOverlay == overlay) {
      setHover(null, null, null);
    }
    if (_grabOverlay == overlay) {
      _grab = null;
      _grabOverlay = null;
    }
  }

  /**
   * Draws the panels that are up, those at higher levels (and of the same level, those added
   * later) over the others.
   */
  protected void drawOverlays (Renderer renderer)
  {
    if (!_view.isShowing() || _view.getWidth() <= 0 || _view.getHeight() <= 0) {
      return;
    }
    float scale = _ctx.getPixelScaleFactor();
    _drawn.clear();
    _drawn.addAll(_overlays);
    _drawn.sort(Comparator.comparingInt(Overlay::getLevel));
    int viewHeight = renderer.getViewport().height;
    for (Overlay overlay : _drawn) {
      if (overlay.isShowing()) {
        overlay.draw(renderer, scale, viewHeight);
      }
    }
  }

  /**
   * Returns the panel that's up at a point of the view (the topmost, where they overlap), or null.
   */
  protected Overlay overlayAt (int x, int y)
  {
    Overlay found = null;
    for (Overlay overlay : _overlays) {
      if (overlay.isShowing() && overlay.isInteractive() && overlay.contains(x, y) &&
          (found == null || overlay.getLevel() >= found.getLevel())) {
        found = overlay;
      }
    }
    return found;
  }

  protected void pressed (MouseEvent e)
  {
    hideTooltip();
    if (_grabOverlay != null) {
      // another button while one is held goes to the same place
      _grabButtons++;
      if (_grab != null) {
        forward(e, _grab, _grabOverlay);
      }
      e.consume();
      return;
    }
    Overlay overlay = overlayAt(e.getX(), e.getY());
    if (overlay == null) {
      // a press on the scene; the panels sit out whatever it starts
      setHover(null, null, e);
      _sceneButtons++;
      return;
    }
    Component target = overlay.targetAt(e.getX(), e.getY());
    _grab = target;
    _grabOverlay = overlay;
    _grabButtons++;
    if (target != null) {
      forward(e, target, overlay);
    }
    e.consume();
  }

  protected void released (MouseEvent e)
  {
    if (_grabOverlay == null) {
      _sceneButtons = Math.max(0, _sceneButtons - 1);
      if (_sceneButtons == 0) {
        moved(e);
      }
      return;
    }
    Component target = _grab;
    Overlay overlay = _grabOverlay;
    if (target != null) {
      forward(e, target, overlay);
    }
    e.consume();
    if (--_grabButtons <= 0) {
      _grabButtons = 0;
      _grab = null;
      _grabOverlay = null;
      _clickTarget = target;
      // the pointer may have been taken somewhere else while the button was held
      updateHover(e);
    }
  }

  protected void clicked (MouseEvent e)
  {
    Component target = _clickTarget;
    _clickTarget = null;
    Overlay overlay = overlayAt(e.getX(), e.getY());
    // as in Swing, a click only counts where the press and release both were
    if (target != null && overlay != null && overlay.targetAt(e.getX(), e.getY()) == target) {
      forward(e, target, overlay);
      e.consume();
    }
  }

  protected void moved (MouseEvent e)
  {
    if (_sceneButtons > 0) {
      return;
    }
    updateHover(e);
    if (_hover != null) {
      forward(e, _hover, _hoverOverlay);
      // which may have changed its cursor for the part of it the pointer is now on
      updateCursor();
      e.consume();
    }
  }

  protected void dragged (MouseEvent e)
  {
    if (_grabOverlay != null) {
      if (_grab != null) {
        forward(e, _grab, _grabOverlay);
      }
      e.consume();
    }
  }

  protected void wheeled (MouseWheelEvent e)
  {
    Overlay overlay = overlayAt(e.getX(), e.getY());
    if (overlay == null || _sceneButtons > 0) {
      return;
    }
    hideTooltip();
    e.consume();
    // the wheel goes to the innermost component listening for it (a scroll pane, typically),
    // which Swing does itself only for components on screen
    for (Component comp = overlay.deepestAt(e.getX(), e.getY()); comp != null;
        comp = comp.getParent()) {
      if (comp.getMouseWheelListeners().length > 0 && comp.isEnabled()) {
        Point point = overlay.toComponent(comp, e.getX(), e.getY());
        comp.dispatchEvent(new MouseWheelEvent(comp, e.getID(), e.getWhen(),
          e.getModifiersEx(), point.x, point.y, e.getXOnScreen(), e.getYOnScreen(),
          e.getClickCount(), false, e.getScrollType(), e.getScrollAmount(), e.getWheelRotation(),
          e.getPreciseWheelRotation()));
        return;
      }
      if (comp == overlay.getSurface()) {
        return;
      }
    }
  }

  /**
   * Moves the hover to the component under the pointer, if it's somewhere else.
   */
  protected void updateHover (MouseEvent e)
  {
    if (_grabOverlay != null || _sceneButtons > 0) {
      return;
    }
    Overlay overlay = overlayAt(e.getX(), e.getY());
    Component target = overlay == null ? null : overlay.targetAt(e.getX(), e.getY());
    setHover(target, overlay, e);
  }

  /**
   * Tells the component under the pointer that it's no longer there and the new one that it is.
   */
  protected void setHover (Component target, Overlay overlay, MouseEvent cause)
  {
    if (target == _hover) {
      updateCursor();
      return;
    }
    Component old = _hover;
    Overlay oldOverlay = _hoverOverlay;
    _hover = target;
    _hoverOverlay = target == null ? null : overlay;
    int x = cause == null ? -1 : cause.getX(), y = cause == null ? -1 : cause.getY();
    long when = cause == null ? System.currentTimeMillis() : cause.getWhen();
    int modifiers = cause == null ? 0 : cause.getModifiersEx();
    if (old != null) {
      Point point = oldOverlay.toComponent(old, x, y);
      old.dispatchEvent(new MouseEvent(old, MouseEvent.MOUSE_EXITED, when, modifiers,
        point.x, point.y, 0, false));
    }
    hideTooltip();
    if (target != null) {
      Point point = overlay.toComponent(target, x, y);
      MouseEvent entered = new MouseEvent(target, MouseEvent.MOUSE_ENTERED, when, modifiers,
        point.x, point.y, 0, false);
      target.dispatchEvent(entered);
      scheduleTooltip(target, overlay, entered);
    }
    updateCursor();
  }

  /**
   * Shows the cursor of the component under the pointer, or puts back the view's own once the
   * pointer leaves the panels.
   */
  protected void updateCursor ()
  {
    Cursor cursor = _hover == null ? null : _hover.getCursor();
    if (cursor != null) {
      if (_viewCursor == null) {
        _viewCursor = _view.getCursor();
      }
      if (_view.getCursor() != cursor) {
        _view.setCursor(cursor);
      }
    } else if (_viewCursor != null) {
      _view.setCursor(_viewCursor);
      _viewCursor = null;
    }
  }

  /**
   * Passes a mouse event over the view on to a component in a panel.
   */
  protected void forward (MouseEvent e, Component target, Overlay overlay)
  {
    Point point = overlay.toComponent(target, e.getX(), e.getY());
    target.dispatchEvent(new MouseEvent(target, e.getID(), e.getWhen(), e.getModifiersEx(),
      point.x, point.y, e.getXOnScreen(), e.getYOnScreen(), e.getClickCount(),
      e.isPopupTrigger(), e.getButton()));
  }

  /**
   * Starts the wait before the tooltip of the component the pointer just went over comes up.
   */
  protected void scheduleTooltip (Component target, Overlay overlay, MouseEvent entered)
  {
    if (!(target instanceof JComponent)) {
      return;
    }
    _tooltipTimer = new Timer(TOOLTIP_DELAY, e -> {
      _tooltipTimer = null;
      if (_hover != target || _grabOverlay != null || !overlay.isShowing()) {
        return;
      }
      String text = ((JComponent)target).getToolTipText(entered);
      if (text == null || text.isEmpty()) {
        return;
      }
      if (_tooltip == null) {
        _tooltip = new Overlay.Message(this, Overlay.TOOLTIP_LEVEL);
      }
      // below what it's about, unless that's out of the view
      Rectangle bounds = overlay.boundsOf(target);
      boolean below = bounds.y + bounds.height + TOOLTIP_ROOM < _view.getHeight();
      _tooltip.show(text, null, bounds, below, 0);
    });
    _tooltipTimer.setRepeats(false);
    _tooltipTimer.start();
  }

  protected void hideTooltip ()
  {
    if (_tooltipTimer != null) {
      _tooltipTimer.stop();
      _tooltipTimer = null;
    }
    if (_tooltip != null) {
      _tooltip.hide();
    }
  }

  /**
   * Returns the panel holding a component, or null if it's in none of this layer's.
   */
  protected Overlay overlayOf (Component comp)
  {
    Overlay overlay = findOverlay(comp);
    return overlay != null && overlay._layer == this ? overlay : null;
  }

  /**
   * Returns the panel holding a component, in any layer.
   */
  protected static Overlay findOverlay (Component comp)
  {
    for (Component c = comp; c != null; c = c.getParent()) {
      if (c instanceof JComponent) {
        Object overlay = ((JComponent)c).getClientProperty(Overlay.class);
        if (overlay instanceof Overlay) {
          return (Overlay)overlay;
        }
      }
    }
    return null;
  }

  /**
   * Catches the repaint and revalidate requests of the components in the panels.
   */
  protected static void installRepaintManager ()
  {
    if (RepaintManager.currentManager(null) instanceof OverlayRepaintManager) {
      return;
    }
    RepaintManager.setCurrentManager(new OverlayRepaintManager());
  }

  /**
   * The repaint manager that routes the panels' requests to them.
   */
  protected static class OverlayRepaintManager extends RepaintManager
  {
    @Override
    public void addDirtyRegion (JComponent c, int x, int y, int w, int h)
    {
      Overlay overlay = findOverlay(c);
      if (overlay != null) {
        overlay.invalidate();
      } else {
        super.addDirtyRegion(c, x, y, w, h);
      }
    }

    @Override
    public void addInvalidComponent (JComponent c)
    {
      Overlay overlay = findOverlay(c);
      if (overlay != null) {
        overlay.invalidate();
      } else {
        super.addInvalidComponent(c);
      }
    }
  }

  protected final GlContext _ctx;
  protected final Component _view;
  protected final SimpleOverlay _renderable;

  /** The panels over the view, in the order they were added. */
  protected final List<Overlay> _overlays = new ArrayList<>();

  /** The panels in the order they're drawn (reused from frame to frame). */
  protected final List<Overlay> _drawn = new ArrayList<>();

  /** The component under the pointer, which hears about the mouse moving, and its panel. */
  protected Component _hover;
  protected Overlay _hoverOverlay;

  /** Where the held buttons went down on a panel: the component that gets the mouse until
   * they're up, and its panel. */
  protected Component _grab;
  protected Overlay _grabOverlay;
  protected int _grabButtons;

  /** The component the last press and release on the panels went to, for the click after. */
  protected Component _clickTarget;

  /** The number of buttons held that went down on the scene. */
  protected int _sceneButtons;

  /** The view's own cursor, while the pointer is over a panel and shows a component's. */
  protected Cursor _viewCursor;

  /** The tooltip of the component under the pointer and the wait before it comes up. */
  protected Overlay.Message _tooltip;
  protected Timer _tooltipTimer;

  /** The message shown for a moment over the panels, like "copied". */
  protected Overlay.Message _toast;

  /** The layers created, for finding the one a component is in. */
  protected static final List<ViewOverlays> LAYERS = new ArrayList<>();

  /** The priority of the panels among what's drawn over the scene: above all of it. */
  protected static final int PRIORITY = 1000;

  /** How long the pointer rests on a component before its tooltip comes up, in milliseconds. */
  protected static final int TOOLTIP_DELAY = 600;

  /** The room a tooltip needs below what it's about. */
  protected static final int TOOLTIP_ROOM = 40;
}
