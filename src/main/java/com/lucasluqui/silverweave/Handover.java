package com.lucasluqui.silverweave;

import java.util.Timer;

import org.lwjgl.openal.ALC10;

import com.samskivert.util.Interval;
import com.threerings.crowd.chat.client.ChatDirector;
import com.threerings.openal.SoundManager;
import com.threerings.presents.server.PresentsServer;
import com.threerings.presents.server.TimeBaseProvider;

/**
 * Hands what there's only one of in the process over to a second application running in it, and
 * takes it back after, leaving nothing that would hold on to that application.
 *
 * <p>The nested classes are never created, they're only there to get at protected fields.
 */
public class Handover
{
  /**
   * Makes way for the other application. Call before creating it.
   */
  public Handover ()
  {
    // there can't be another sound manager while there's one
    _soundContext = ALC10.alcGetCurrentContext();
    _soundManager = Sound.replace(null);
    // the application's server never stops its timers, some of which go on for minutes
    _timer = Intervals.replace(Intervals.create());
  }

  /**
   * Takes everything back.
   */
  @SuppressWarnings("deprecation")
  public void end ()
  {
    Sound.replace(_soundManager);
    ALC10.alcMakeContextCurrent(_soundContext);
    Intervals.replace(_timer).cancel();

    // the editor has no server or chat, so these can only be the other application's
    PresentsServer.omgr = null;
    PresentsServer.invmgr = null;
    TimeBase.forget();
    Chat.forget();
  }

  protected abstract static class Sound extends SoundManager
  {
    public static SoundManager replace (SoundManager soundmgr)
    {
      SoundManager previous = _soundmgr;
      _soundmgr = soundmgr;
      return previous;
    }

    private Sound ()
    {
      super(null);
    }
  }

  protected abstract static class Intervals extends Interval
  {
    public static Timer create ()
    {
      return createTimer();
    }

    public static Timer replace (Timer timer)
    {
      Timer previous = _timer;
      _timer = timer;
      return previous;
    }
  }

  protected abstract static class TimeBase extends TimeBaseProvider
  {
    public static void forget ()
    {
      _invmgr = null;
      _omgr = null;
    }
  }

  protected abstract static class Chat extends ChatDirector
  {
    public static void forget ()
    {
      _handlers.clear();
    }

    private Chat ()
    {
      super(null, null);
    }
  }

  /** What we set aside. */
  protected final SoundManager _soundManager;
  protected final long _soundContext;
  protected final Timer _timer;
}
