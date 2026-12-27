package fr.roaddeck.launcher;

import static org.junit.Assert.*;
import org.junit.Test;

/** Synthetic FFT inputs only. No output device, recording permission, or audio files. */
public final class PlaybackSpectrumTest {
    @Test public void rejectsSilenceNoiseTrebleAndMissingBins() {
        PlaybackSpectrum.BassPulse detector=new PlaybackSpectrum.BassPulse();
        assertEquals(0f,detector.sample(null,48000,0),0f);
        byte[] fft=new byte[1024];
        assertEquals(0f,detector.sample(fft,48000,45),0f);
        fft[0]=100;fft[1]=100;fft[120]=100;fft[121]=-127;
        fft[2]=1;
        assertEquals(0f,detector.sample(fft,48000,90),0f);
        fft[2]=95;
        assertEquals(0f,detector.sample(fft,0,135),0f);
        assertEquals(0f,detector.sample(new byte[128],48000,180),0f);
    }

    @Test public void normalizesBassAndDoesNotRetriggerOnSustainedTone() {
        PlaybackSpectrum.BassPulse detector=new PlaybackSpectrum.BassPulse();
        byte[] fft=new byte[1024];
        detector.sample(fft,44100,0);
        fft[5]=-6;
        float gentle=detector.sample(fft,44100,45);
        assertTrue(gentle>0 && gentle<1);
        for(int i=2;i<12;i++) assertEquals(0f,detector.sample(fft,44100,45*i),0f);
        fft[5]=-127;
        assertEquals(1f,detector.sample(fft,44100,540),0f);
        detector.reset();
        assertEquals(0f,detector.sample(fft,44100,585),0f);
    }

    @Test public void gatesPeaksAtFivePerSecondAndResetsAfterGaps() {
        PlaybackSpectrum.BassPulse detector=new PlaybackSpectrum.BassPulse();
        byte[] fft=new byte[512];
        long last=-200;
        int count=0;
        for(int i=0;i<100;i++){
            long now=i*10L;
            fft[2]=(byte)(i%2==0?0:80);
            float level=detector.sample(fft,48000,now);
            if(level>0){
                assertTrue(now-last>=200);
                assertTrue(level<=1f);
                last=now;count++;
            }
        }
        assertEquals(5,count);
        fft[2]=0;
        detector.sample(fft,48000,1000);
        fft[2]=120;
        assertEquals(0f,detector.sample(fft,48000,1600),0f);
    }
}
