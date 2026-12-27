package com.mcord;
import android.app.Activity;
import android.media.*;
import android.media.audiofx.NoiseSuppressor;
import android.os.Bundle;
import android.widget.*;
import java.io.*;
import java.nio.*;

public class MainActivity extends Activity {
  final Dsp dsp=new Dsp();
  volatile boolean running, monitor, recording;
  Thread worker; ProgressBar meter; TextView status; Button start;
  LinearLayout root; SeekBar[] bars=new SeekBar[5];
  // gain, bass, treble, noise reduction, compression ratio, AGC target
  final String[] names={"Normal","Loud","Extra Loud","Maximum Clean"};
  final float[][] presets={{0,0,0,8,2,-22},{4,0,2,10,3,-18},{9,-1,3,12,5,-15},{3,-2,3,18,4,-16}};

  public void onCreate(Bundle s){
    super.onCreate(s);
    getWindow().addFlags(128); // keep screen on
    root=new LinearLayout(this); root.setOrientation(1); root.setPadding(40,80,40,80);
    ScrollView sv=new ScrollView(this); sv.addView(root); setContentView(sv);
    status=text("MCord: stopped");
    meter=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal); meter.setMax(60); root.addView(meter);
    start=button("Start",()->{ if(running) stop(); else begin(); });
    for(int i=0;i<4;i++){ final float[] p=presets[i]; button(names[i],()->apply(p)); }
    bars[0]=slider("Digital gain (dB)",-6,24,v->dsp.gainDb=v);
    bars[1]=slider("Bass (dB)",-12,12,v->dsp.bassDb=v);
    bars[2]=slider("Treble (dB)",-12,12,v->dsp.trebleDb=v);
    bars[3]=slider("Noise reduction (dB)",0,24,v->dsp.nrDb=v);
    bars[4]=slider("Compression ratio",1,8,v->dsp.ratio=v);
    toggle("Automatic gain control",true,v->dsp.agc=v);
    toggle("Send to headphone/USB output (speaker will howl)",false,v->monitor=v);
    button("Record processed audio (tap again to stop)",()->{ if(running) recording=!recording; });
    button("Play last recording",()->{ if(recording) return;
      try{ MediaPlayer m=new MediaPlayer(); m.setDataSource(wav().getPath()); m.prepare(); m.start(); m.setOnCompletionListener(MediaPlayer::release); }
      catch(IOException e){ status.setText("No recording yet"); } });
    apply(presets[0]);
  }
  interface F{ void set(int v); } interface B{ void set(boolean v); }
  TextView text(String s){ TextView t=new TextView(this); t.setText(s); root.addView(t); return t; }
  Button button(String s,Runnable r){ Button b=new Button(this); b.setText(s); b.setOnClickListener(v->r.run()); root.addView(b); return b; }
  void toggle(String s,boolean on,B f){ Switch w=new Switch(this); w.setText(s); w.setChecked(on); w.setOnCheckedChangeListener((v,c)->f.set(c)); root.addView(w); }
  SeekBar slider(String name,int min,int max,F f){
    TextView t=text(name); SeekBar b=new SeekBar(this); b.setMin(min); b.setMax(max); root.addView(b);
    b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
      public void onProgressChanged(SeekBar s,int v,boolean u){ t.setText(name+": "+v); f.set(v); }
      public void onStartTrackingTouch(SeekBar s){} public void onStopTrackingTouch(SeekBar s){} });
    return b;
  }
  void apply(float[] p){ for(int i=0;i<5;i++) bars[i].setProgress((int)p[i]); dsp.agcTargetDb=p[5]; }
  File wav(){ return new File(getExternalFilesDir(null),"mcord-test.wav"); }

  void begin(){
    if(checkSelfPermission("android.permission.RECORD_AUDIO")!=0){ requestPermissions(new String[]{"android.permission.RECORD_AUDIO"},1); return; }
    running=true; start.setText("Stop"); status.setText("MCord: processing");
    worker=new Thread(this::loop); worker.start();
  }
  void stop(){
    running=false; recording=false;
    if(worker!=null) try{ worker.join(1000); }catch(InterruptedException ignored){}
    start.setText("Start"); status.setText("MCord: stopped"); meter.setProgress(0);
  }
  protected void onStop(){ super.onStop(); stop(); }

  @SuppressWarnings("MissingPermission")
  void loop(){
    android.os.Process.setThreadPriority(-19);
    int rate=48000, n=480;
    AudioRecord in=null; AudioTrack out=null; NoiseSuppressor ns=null; RandomAccessFile file=null;
    try{
      in=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,rate,16,AudioFormat.ENCODING_PCM_FLOAT,
        Math.max(n*8,AudioRecord.getMinBufferSize(rate,16,4)));
      if(NoiseSuppressor.isAvailable()){ ns=NoiseSuppressor.create(in.getAudioSessionId()); if(ns!=null) ns.setEnabled(true); }
      out=new AudioTrack.Builder()
        .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(4).setChannelMask(12).build())
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate,12,4)).build();
      in.startRecording(); out.play();
      float[] mono=new float[n], st=new float[n*2]; int frames=0;
      while(running){
        int r=in.read(mono,0,n,AudioRecord.READ_BLOCKING);
        if(r<=0) throw new IOException("mic read "+r);
        dsp.process(mono,r);
        float peak=0;
        for(int i=0;i<r;i++){ peak=Math.max(peak,Math.abs(mono[i])); st[2*i]=st[2*i+1]=monitor?mono[i]:0; }
        out.write(st,0,r*2,AudioTrack.WRITE_NON_BLOCKING);
        int level=(int)Math.max(0,60+Dsp.db(peak)); runOnUiThread(()->meter.setProgress(level));
        if(recording){
          if(file==null){ file=new RandomAccessFile(wav(),"rw"); file.setLength(0); file.write(new byte[44]); frames=0; }
          ByteBuffer bb=ByteBuffer.allocate(r*4).order(ByteOrder.LITTLE_ENDIAN);
          for(int i=0;i<r;i++){ short v=(short)(mono[i]*32767); bb.putShort(v).putShort(v); }
          file.write(bb.array()); frames+=r;
        } else if(file!=null){ finish(file,frames); file=null; }
      }
      if(file!=null) finish(file,frames);
    }catch(Exception e){ runOnUiThread(()->status.setText("Audio error: "+e.getMessage())); }
    finally{ if(ns!=null) ns.release(); if(in!=null) in.release(); if(out!=null) out.release(); }
  }
  void finish(RandomAccessFile f,int frames) throws IOException{
    ByteBuffer h=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
    h.put("RIFF".getBytes()).putInt(36+frames*4).put("WAVEfmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)2)
     .putInt(48000).putInt(192000).putShort((short)4).putShort((short)16).put("data".getBytes()).putInt(frames*4);
    f.seek(0); f.write(h.array()); f.close();
  }
}
