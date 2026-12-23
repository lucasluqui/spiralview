//
// $Id$
//
// Clyde library - tools for developing networked games
// Copyright (C) 2005-2012 Three Rings Design, Inc.
// http://code.google.com/p/clyde/
//
// Redistribution and use in source and binary forms, with or without modification, are permitted
// provided that the following conditions are met:
//
// 1. Redistributions of source code must retain the above copyright notice, this list of
//    conditions and the following disclaimer.
// 2. Redistributions in binary form must reproduce the above copyright notice, this list of
//    conditions and the following disclaimer in the documentation and/or other materials provided
//    with the distribution.
//
// THIS SOFTWARE IS PROVIDED BY THE AUTHOR ``AS IS'' AND ANY EXPRESS OR IMPLIED WARRANTIES,
// INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A
// PARTICULAR PURPOSE ARE DISCLAIMED.  IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY DIRECT,
// INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED
// TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
// INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT
// LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
// SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

package com.threerings.opengl;

import java.awt.AWTException;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.EventQueue;
import java.awt.LayoutManager;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.event.ComponentListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.awt.event.MouseWheelListener;

import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.event.MouseInputAdapter;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.awt.AWTGLCanvas;
import org.lwjgl.opengl.awt.GLData;
import org.lwjgl.system.Platform;

import com.lucasluqui.spiralview.SharedGLState;
import com.lucasluqui.spiralview.StableWin32GLCanvas;

import static com.threerings.opengl.Log.log;

/**
 * A canvas that uses lwjgl3-awt to embed an OpenGL context in a Swing panel.
 * This replaces the old LWJGL 2 Display.setParent() approach.
 *
 * <p>spiralview: a copy of clyde 1.2.1's canvas that holds the drawing surface only while drawing a
 * frame. clyde's keeps it locked between frames, and on Linux that lock is AWT's toolkit lock,
 * which starves AWT's X11 thread and makes the editors crawl. The context also stays current between
 * frames, where clyde's attaches and detaches it twice for each one, which is suspected of slowing
 * the editors down while Discord captures them. The changes from clyde's are marked "spiralview".
 */
public class GlCanvas extends JPanel
{
  /**
   * Creates a new canvas.
   */
  public GlCanvas (final int antialiasingLevel)
  {
    super(new BorderLayout());

    // configure the GL data for the context
    GLData data = new GLData();
    data.samples = antialiasingLevel;
    data.depthSize = 24;
    data.stencilSize = 8;
    data.alphaSize = 0; // no framebuffer alpha to avoid compositing issues on macOS
    data.doubleBuffer = true;
    // Request a 3.2+ compatibility profile for legacy OpenGL. The version must be set
    // alongside the profile: lwjgl3-awt rejects a non-null profile with version < 3.2,
    // since the OpenGL profile concept doesn't exist below 3.2. Drivers will typically
    // hand back a higher compatibility context (4.x) than the minimum we ask for.
    data.majorVersion = 3;
    data.minorVersion = 2;
    data.profile = GLData.Profile.COMPATIBILITY;

    // create the AWT GL canvas
    _awtCanvas = new LockableGLCanvas(data);

    add(_awtCanvas, BorderLayout.CENTER);

    JPopupMenu.setDefaultLightWeightPopupEnabled(false);
    _awtCanvas.setFocusable(false);

    addTrackingListener();
  }

  /**
   * spiralview: creates a canvas that draws to another's surface, with its OpenGL context, in place of
   * having its own. The other must have been {@link #lend lent} before, and {@link #embedGuest} puts
   * this one to work.
   */
  protected GlCanvas (GlCanvas host)
  {
    super(new BorderLayout());
    _host = host;
    _awtCanvas = host._awtCanvas;
    addTrackingListener();
  }

  /**
   * Listens to the mouse going over the canvas and pressing on it.
   */
  private void addTrackingListener ()
  {
    // Track whether the mouse is over the canvas (for the getMousePosition override,
    // which can't use the default JPanel behavior because the heavyweight child
    // covers the panel), and route focus to this panel on mouse press so it
    // receives subsequent key events.
    MouseInputAdapter listener = new MouseInputAdapter() {
      @Override public void mouseEntered (MouseEvent event) { _entered = true; }
      @Override public void mouseExited (MouseEvent event) { _entered = false; }
      @Override public void mousePressed (MouseEvent event) { requestFocusInWindow(); }
    };
    // Attach to _awtCanvas (heavyweight) since it sits on top and intercepts events
    // that would otherwise go to this JPanel.
    _awtCanvas.addMouseListener(listener);
  }

  /**
   * spiralview: gets the surface ready to be used by another canvas, created with this one as its
   * host. Must be {@link #pause paused} already. Nothing that listens to this canvas hears about the
   * mouse or changes in size until {@link #takeBack}.
   */
  public void lend ()
  {
    _mouseListeners = _awtCanvas.getMouseListeners();
    _motionListeners = _awtCanvas.getMouseMotionListeners();
    _wheelListeners = _awtCanvas.getMouseWheelListeners();
    clearMouseListeners();
    _sizeListeners = getComponentListeners();
    for (ComponentListener listener : _sizeListeners) {
      removeComponentListener(listener);
    }
  }

  /**
   * spiralview: has another canvas draw to the surface, starting with the next frame.
   *
   * @param view what holds the canvas. It's put behind the surface, at the same size, so that the
   * canvas has a place in the window and can have the focus.
   */
  public void embedGuest (GlCanvas guest, Component view)
  {
    if (!_awtCanvas.isInitialized()) {
      throw new IllegalStateException("The view isn't up yet.");
    }
    makeCurrent();
    _savedState = new SharedGLState();
    _guest = guest;
    _guestView = view;
    // (the layout remembers where the surface goes, even while it isn't in use)
    _ownLayout = getLayout();
    setLayout(null);
    add(view);
    revalidate();
  }

  /**
   * spiralview: takes the surface back from the other canvas, if it ever got to it, leaving the
   * context current. This canvas's renderer must be {@link SharedGLState#invalidate invalidated}
   * after, and drawing {@link #resume resumed}.
   */
  public void takeBack ()
  {
    if (_guest != null) {
      remove(_guestView);
      setLayout(_ownLayout);
      revalidate();
      _guest = null;
      _guestView = null;
      _ownLayout = null;
      makeCurrent();
      _savedState.restore();
      _savedState = null;
      _awtCanvas.setCursor(null);
      // the surface may have another size now
      _renderedWidth = _renderedHeight = 0;
    }
    if (_mouseListeners == null) {
      return;
    }
    clearMouseListeners();
    for (MouseListener listener : _mouseListeners) {
      _awtCanvas.addMouseListener(listener);
    }
    for (MouseMotionListener listener : _motionListeners) {
      _awtCanvas.addMouseMotionListener(listener);
    }
    for (MouseWheelListener listener : _wheelListeners) {
      _awtCanvas.addMouseWheelListener(listener);
    }
    for (ComponentListener listener : _sizeListeners) {
      addComponentListener(listener);
    }
    _mouseListeners = null;
    _motionListeners = null;
    _wheelListeners = null;
    _sizeListeners = null;
  }

  private void clearMouseListeners ()
  {
    for (MouseListener listener : _awtCanvas.getMouseListeners()) {
      _awtCanvas.removeMouseListener(listener);
    }
    for (MouseMotionListener listener : _awtCanvas.getMouseMotionListeners()) {
      _awtCanvas.removeMouseMotionListener(listener);
    }
    for (MouseWheelListener listener : _awtCanvas.getMouseWheelListeners()) {
      _awtCanvas.removeMouseWheelListener(listener);
    }
  }

  /**
   * spiralview: returns whether this canvas draws to another's surface.
   */
  public boolean isGuest ()
  {
    return _host != null;
  }

  @Override
  public void doLayout ()
  {
    if (_guest == null) {
      super.doLayout();
      return;
    }
    for (Component comp : getComponents()) {
      comp.setBounds(0, 0, getWidth(), getHeight());
    }
  }

  @Override
  public void setCursor (Cursor cursor)
  {
    super.setCursor(cursor);
    if (_host != null) {
      // the surface isn't inside of this canvas, so it doesn't follow it by itself
      _awtCanvas.setCursor(cursor);
    }
  }

  /**
   * Returns the framebuffer width in pixels (may differ from component width on HiDPI/Retina).
   */
  public int getFramebufferWidth ()
  {
    return _awtCanvas.getFramebufferWidth();
  }

  /**
   * Returns the framebuffer height in pixels (may differ from component height on HiDPI/Retina).
   */
  public int getFramebufferHeight ()
  {
    return _awtCanvas.getFramebufferHeight();
  }

  /**
   * Enables or disables vsync.
   */
  public void setVSyncEnabled (boolean vsync)
  {
    // TODO: implement vsync for lwjgl3-awt (requires platform-specific CGL/WGL/GLX calls).
    // The GlCanvasTool frame limiter (Thread.sleep) provides adequate rate control for tools.
  }

  /**
   * Makes the canvas context current.
   */
  public void makeCurrent ()
  {
    // spiralview: the context is made current (so that GL calls can be made outside of the
    // render callback, e.g. during scene/resource loading) without keeping the surface locked
    try {
      _awtCanvas.makeContextCurrent();
    } catch (AWTException e) {
      log.warning("Failed to make the GL context current.", e);
    }
  }

  /**
   * Releases the GL context after a manual {@link #makeCurrent()} call.
   */
  public void releaseCurrent ()
  {
    // spiralview: the surface isn't held between frames, so there's only the context to let go
    try {
      _awtCanvas.clearContext();
    } catch (AWTException e) {
      log.warning("Failed to release the GL context.", e);
    }
  }

  /**
   * spiralview: releases the drawing surface in the middle of a frame, keeping the context current,
   * so that AWT can get on with things (on Linux, the surface lock is its toolkit lock) during a
   * long wait. Must be followed by {@link #resumeContextLock} before any more drawing or the buffer
   * swap, and only called while a frame is being drawn.
   */
  public void pauseContextLock ()
  {
    _awtCanvas.pauseLock();
  }

  /**
   * spiralview: takes back the drawing surface released by {@link #pauseContextLock}.
   */
  public void resumeContextLock ()
  {
    _awtCanvas.resumeLock();
  }

  /**
   * spiralview: stops drawing frames, leaving the context as it is (and current), so that another
   * canvas can have the thread to itself for a while.
   */
  public void pause ()
  {
    _updater = null;
  }

  /**
   * spiralview: goes back to drawing frames after {@link #pause}.
   */
  public void resume ()
  {
    if (_updater == null && _awtCanvas.isDisplayable()) {
      startUpdating();
    }
  }

  /**
   * spiralview: stops drawing for good and deletes the context along with everything in it. For
   * canvases taken out of a window that stays up; lwjgl3-awt only forgets about the context. Call
   * before removing the canvas.
   */
  public void destroyContext ()
  {
    pause();
    if (_host != null) {
      // it's the other canvas's
      return;
    }
    try {
      _awtCanvas.deleteContext();
    } catch (AWTException e) {
      log.warning("Failed to delete the GL context.", e);
    }
  }

  /**
   * Shuts down the canvas.
   */
  public void shutdown ()
  {
    stopUpdating();
    if (_host == null) {
      _awtCanvas.disposeCanvas();
    }
  }

  // Forward external mouse listener registration to the heavyweight GL canvas,
  // which sits on top and receives all mouse events.
  @Override
  public synchronized void addMouseListener (MouseListener l)
  {
    _awtCanvas.addMouseListener(l);
  }

  @Override
  public synchronized void addMouseMotionListener (MouseMotionListener l)
  {
    _awtCanvas.addMouseMotionListener(l);
  }

  @Override
  public synchronized void addMouseWheelListener (MouseWheelListener l)
  {
    _awtCanvas.addMouseWheelListener(l);
  }

  @Override
  public synchronized void removeMouseListener (MouseListener l)
  {
    _awtCanvas.removeMouseListener(l);
  }

  @Override
  public synchronized void removeMouseMotionListener (MouseMotionListener l)
  {
    _awtCanvas.removeMouseMotionListener(l);
  }

  @Override
  public synchronized void removeMouseWheelListener (MouseWheelListener l)
  {
    _awtCanvas.removeMouseWheelListener(l);
  }

  @Override
  public void addNotify ()
  {
    super.addNotify();
    // Start the render loop once the canvas has a native peer
    startUpdating();
  }

  @Override
  public void removeNotify ()
  {
    super.removeNotify();
    stopUpdating();
  }

  @Override
  public Point getMousePosition ()
  {
    return _entered ? getRelativeMouseLocation() : null;
  }

  /**
   * Override to perform custom initialization.
   * Called once when the GL context is first created.
   */
  protected void didInit ()
  {
  }

  /**
   * Starts calling {@link #updateFrame} regularly.
   */
  protected void startUpdating ()
  {
    _updater = new Runnable() {
      public void run () {
        // spiralview: only the latest, or one still queued when the canvas was paused would run
        // alongside the one started when it was resumed
        if (_updater == this) {
          updateFrame();
          EventQueue.invokeLater(this);
        }
      }
    };
    EventQueue.invokeLater(_updater);
  }

  /**
   * Stops calling {@link #updateFrame}.
   */
  protected void stopUpdating ()
  {
    _updater = null;
    releaseCurrent();
  }

  /**
   * Updates and, if the canvas is showing, renders the scene and swaps the buffers.
   * The lwjgl3-awt render() call makes the context current, calls paintGL()
   * (which runs updateView + renderView + swapBuffers), then releases the context.
   */
  protected void updateFrame ()
  {
    // spiralview: render() handles the first frame and those after a resize, releasing the context
    // after, so it's made current again. Other frames hold the surface only while drawing. The
    // context stays current on the AWT thread, but the surface is free between frames.
    try {
      int width = _awtCanvas.getWidth(), height = _awtCanvas.getHeight();
      if (!_awtCanvas.isInitialized() || width != _renderedWidth || height != _renderedHeight) {
        _renderedWidth = width;
        _renderedHeight = height;
        _awtCanvas.render();
        _awtCanvas.makeContextCurrent();
      } else {
        _awtCanvas.renderFrame();
      }
    } catch (Exception e) {
      log.warning("Caught exception in frame loop.", e);
    }
  }

  /**
   * Override to perform any updates that are required even if not rendering.
   */
  protected void updateView ()
  {
  }

  /**
   * Override to render the contents of the canvas.
   */
  protected void renderView ()
  {
  }

  /**
   * Returns the location of the mouse pointer relative to this component.
   */
  protected Point getRelativeMouseLocation ()
  {
    java.awt.PointerInfo info = MouseInfo.getPointerInfo();
    if (info == null) {
      return new Point(0, 0);
    }
    Point pt = info.getLocation();
    SwingUtilities.convertPointFromScreen(pt, this);
    return pt;
  }

  /**
   * AWTGLCanvas subclass that exposes context lock/unlock for use outside the render callback.
   */
  protected class LockableGLCanvas extends AWTGLCanvas
  {
    public LockableGLCanvas (GLData data) {
      super(data);
      // spiralview: Windows can hand out a different device context for each frame, which is also
      // suspected of slowing the editors down while Discord captures them, so stick to one
      if (Platform.get() == Platform.WINDOWS) {
        platformCanvas = new StableWin32GLCanvas();
      }
    }
    @Override public void initGL () {
      _capabilities = GL.createCapabilities();
      GlCanvas.this.didInit();
    }
    @Override public void paintGL () {
      // spiralview: the surface may be on loan to another canvas
      GlCanvas canvas = _guest == null ? GlCanvas.this : _guest;
      if (canvas._host != null && !canvas._guestInitialized) {
        canvas._guestInitialized = true;
        canvas.didInit();
      }
      canvas.updateView();
      if (isShowing()) {
        canvas.renderView();
      }
      swapBuffers();
    }
    public void lockContext () { beforeRender(); }
    public void unlockContext () { afterRender(); }

    @Override protected void beforeRender () {
      super.beforeRender();
      useCapabilities();
    }

    // spiralview: the following hold the surface only for as long as they need it

    /**
     * Checks whether the context has been created and set up by a first {@link #render}.
     */
    public boolean isInitialized ()
    {
      return initCalled && context != 0L;
    }

    /**
     * Makes the context current on this thread, if it isn't already, leaving the surface unlocked.
     */
    public void makeContextCurrent ()
      throws AWTException
    {
      if (context == 0L || !isDisplayable()) {
        return;
      }
      platformCanvas.lock();
      try {
        attachContext();
      } finally {
        platformCanvas.unlock();
      }
    }

    /**
     * Makes the context no longer current on this thread, if it is.
     */
    public void clearContext ()
      throws AWTException
    {
      if (context == 0L || !isDisplayable()) {
        return;
      }
      platformCanvas.lock();
      try {
        if (platformCanvas.isCurrent(context)) {
          platformCanvas.makeCurrent(0L);
        }
      } finally {
        platformCanvas.unlock();
      }
    }

    /**
     * Releases the surface locked for the frame being drawn.
     */
    public void pauseLock ()
    {
      try {
        platformCanvas.unlock();
      } catch (AWTException e) {
        throw new RuntimeException("Failed to unlock Canvas", e);
      }
    }

    /**
     * Locks the surface again after {@link #pauseLock}.
     */
    public void resumeLock ()
    {
      try {
        platformCanvas.lock();
      } catch (AWTException e) {
        throw new RuntimeException("Failed to lock Canvas", e);
      }
    }

    /**
     * Draws a frame and swaps it in, holding the surface only while doing so and leaving the
     * context current after.
     */
    public void renderFrame ()
      throws AWTException
    {
      platformCanvas.lock();
      try {
        attachContext();
        paintGL();
      } finally {
        platformCanvas.unlock();
      }
    }

    /**
     * Deletes the context, if there is one.
     */
    public void deleteContext ()
      throws AWTException
    {
      if (context == 0L || !isDisplayable()) {
        return;
      }
      clearContext();
      platformCanvas.deleteContext(context);
      context = 0L;
      initCalled = false;
      _capabilities = null;
    }

    /**
     * Makes the context current if it isn't already. The surface must be locked.
     */
    protected void attachContext ()
      throws AWTException
    {
      if (platformCanvas.isCurrent(context)) {
        return;
      }
      if (!platformCanvas.makeCurrent(context)) {
        throw new AWTException("Failed to make the GL context current");
      }
      useCapabilities();
    }

    /**
     * Has LWJGL go by our context's capabilities, which it keeps per thread rather than per
     * context: another canvas may have been using this thread.
     */
    protected void useCapabilities ()
    {
      if (_capabilities != null) {
        GL.setCapabilities(_capabilities);
      }
    }

    /** What our context can do, once it's been set up. */
    protected GLCapabilities _capabilities;
  }

  /** The lwjgl3-awt GL canvas that provides the actual OpenGL surface. */
  protected LockableGLCanvas _awtCanvas;

  /** spiralview: the size of the canvas when the last frame went through {@link
   * AWTGLCanvas#render}, which picks up the framebuffer's size. */
  protected int _renderedWidth, _renderedHeight;

  /** spiralview: the canvas whose surface we draw to, if not our own, and whether we've been
   * initialized since. */
  protected GlCanvas _host;
  protected boolean _guestInitialized;

  /** spiralview: the canvas drawing to our surface, if any, what holds it, and what to put back
   * after. */
  protected GlCanvas _guest;
  protected Component _guestView;
  protected LayoutManager _ownLayout;
  protected SharedGLState _savedState;

  /** spiralview: our listeners while the surface is lent, null otherwise. */
  protected MouseListener[] _mouseListeners;
  protected MouseMotionListener[] _motionListeners;
  protected MouseWheelListener[] _wheelListeners;
  protected ComponentListener[] _sizeListeners;

  /** Whether the mouse is over the component. */
  protected boolean _entered;

  /** The runnable that updates the frame. */
  protected Runnable _updater;
}
