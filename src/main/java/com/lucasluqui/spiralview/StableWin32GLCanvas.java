package com.lucasluqui.spiralview;

import java.nio.IntBuffer;

import org.lwjgl.opengl.WGL;
import org.lwjgl.opengl.awt.PlatformWin32GLCanvas;
import org.lwjgl.system.windows.GDI32;
import org.lwjgl.system.windows.User32;

/**
 * Draws to the window through a single device context, held for as long as the window is around.
 *
 * <p>lwjgl3-awt uses the one AWT hands out whenever the surface is locked, which can be a different
 * one each time. Discord hooks into the buffer swap to capture the window (for streams and Clips),
 * and slowed the Crucible Editor down to a crawl, where it changes nearly every frame. It changes
 * far less often with our {@code GlCanvas}, this makes sure that it never does.
 */
public class StableWin32GLCanvas extends PlatformWin32GLCanvas
{
  @Override
  public boolean makeCurrent (long context)
  {
    if (context == 0L) return super.makeCurrent(context);
    long dc = getStableDC();
    return dc == 0L ? super.makeCurrent(context) : WGL.wglMakeCurrent((IntBuffer) null, dc, context);
  }

  @Override
  public boolean swapBuffers ()
  {
    long dc = getStableDC();
    return dc == 0L ? super.swapBuffers() : GDI32.SwapBuffers((IntBuffer) null, dc);
  }

  @Override
  public void dispose ()
  {
    releaseStableDC();
    super.dispose();
  }

  /**
   * Returns the window's device context, or 0 if there's none to be had.
   */
  private long getStableDC ()
  {
    // the window is a new one if the canvas was taken out and put back in
    if (_dcWindow != hwnd) {
      releaseStableDC();
      if (hwnd != 0L) {
        _dc = User32.GetDC(hwnd);
        _dcWindow = hwnd;
      }
    }
    return _dc;
  }

  private void releaseStableDC ()
  {
    if (_dc != 0L) User32.ReleaseDC(_dcWindow, _dc);
    _dc = 0L;
    _dcWindow = 0L;
  }

  /** The device context we're holding on to, and the window it's for. */
  private long _dc, _dcWindow;
}
