package com.tuempresa.tiltball;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;

import androidx.annotation.Nullable;

public class GameView extends View implements SensorEventListener {

    private enum State { START, PLAY, WIN }
    private State state = State.START;

    // Sensores
    private SensorManager sensorManager;
    private Sensor sensor; // preferimos GRAVITY, fallback ACCELEROMETER
    private float ax, ay;            // ejes remapeados (crudos)
    private float smoothAx, smoothAy;// suavizados
    private long lastSensorNanos = 0;

    // Mundo
    private float width, height;

    // Bola
    private float ballX, ballY;
    private float ballVX, ballVY;
    private float ballR = 36f;

    // Meta
    private float goalX, goalY;
    private float goalR = 48f;

    // Física
    private float accelScale = 1400f;
    private float damping = 0.982f;
    private float bounce = -0.35f;

    // Dibujo
    private final Paint pBall = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGoal = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHud  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pWarn = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Tiempo
    private long lastFrameNanos = 0;

    // Vibración
    private Vibrator vibrator;

    // Debug
    private String debugText = "init…";
    private long lastFpsSample = 0;
    private int frames = 0;
    private float fps = 0f;

    public GameView(Context ctx, @Nullable AttributeSet attrs) {
        super(ctx, attrs);

        sensorManager = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            // Preferimos TYPE_GRAVITY (vector de gravedad -> inclinación pura)
            Sensor grav = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (grav != null) {
                sensor = grav;
            } else {
                // Fallback
                sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            }
        }

        vibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);

        // Colores
        pBall.setColor(0xFF3BA8FF);
        pGoal.setColor(0xFF22BB66);
        pText.setColor(0xFFE6E7EB);
        pText.setTextSize(40f);
        pHud.setColor(0x44FFFFFF);
        pWarn.setColor(0xFFFFD54F);
        pWarn.setTextSize(46f);

        setKeepScreenOn(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        width = w;
        height = h;
        resetGame();
        super.onSizeChanged(w, h, oldw, oldh);
    }

    private void resetGame() {
        ballX = width * 0.5f;
        ballY = height * 0.25f;
        ballVX = ballVY = 0f;

        goalX = width * 0.5f;
        goalY = height * 0.78f;

        smoothAx = smoothAy = 0f;
        lastSensorNanos = 0;
    }

    public void onResumeGame() {
        if (sensorManager != null) {
            if (sensor == null) {
                debugText = "Sin sensor disponible";
            } else {
                sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
                debugText = "Registrado: " + sensor.getName();
            }
        }
        lastFrameNanos = System.nanoTime();
        lastFpsSample = lastFrameNanos;
        frames = 0;
        postInvalidateOnAnimation();
    }

    public void onPauseGame() {
        if (sensorManager != null) sensorManager.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (sensor == null || event.sensor.getType() != sensor.getType()) return;

        float rawX = event.values[0];
        float rawY = event.values[1];
        float rawZ = event.values.length > 2 ? event.values[2] : 0f;

        // Remapeo según rotación, para que:
        // - inclinar a la derecha => +X
        // - inclinar hacia arriba => +Y
        int rot = getRotationSafe();
        float mappedX, mappedY;

        switch (rot) {
            case Surface.ROTATION_0:     // portrait
                mappedX = -rawX;
                mappedY =  rawY;
                break;
            case Surface.ROTATION_90:    // landscape izq
                mappedX =  rawY;
                mappedY =  rawX;
                break;
            case Surface.ROTATION_180:   // portrait invertido
                mappedX =  rawX;
                mappedY = -rawY;
                break;
            case Surface.ROTATION_270:   // landscape der
                mappedX = -rawY;
                mappedY = -rawX;
                break;
            default:
                mappedX = -rawX;
                mappedY =  rawY;
        }

        ax = mappedX;
        ay = mappedY;

        // Suavizado
        float alpha = 0.15f;
        smoothAx += alpha * (ax - smoothAx);
        smoothAy += alpha * (ay - smoothAy);

        lastSensorNanos = System.nanoTime();
        debugText = String.format("rot=%d  raw(%.2f,%.2f,%.2f)  map(%.2f,%.2f)",
                rot, rawX, rawY, rawZ, smoothAx, smoothAy);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    protected void onDraw(Canvas c) {
        long now = System.nanoTime();
        if (lastFrameNanos == 0) lastFrameNanos = now;
        float dt = Math.min((now - lastFrameNanos) / 1_000_000_000f, 0.033f);
        lastFrameNanos = now;

        // FPS
        frames++;
        if ((now - lastFpsSample) >= 1_000_000_000L) {
            fps = frames * 1f;
            frames = 0;
            lastFpsSample = now;
        }

        // Fondo + HUD
        c.drawColor(0xFF12131A);
        c.drawRect(new RectF(0, 0, width, dp(56)), pHud);

        if (state == State.PLAY) {
            stepPhysics(dt);
        }

        drawGoal(c);
        drawBall(c);

        switch (state) {
            case START:
                drawCentered(c, "Inclina el celular y lleva la bola a la meta", height * 0.40f, pText);
                drawCentered(c, "Toca para comenzar", height * 0.48f, pText);
                break;
            case PLAY:
                drawCentered(c, "Meta: círculo verde", dp(40), pText);
                break;
            case WIN:
                drawCentered(c, "¡Ganaste! Toca para reiniciar", height * 0.48f, pText);
                break;
        }

        // Debug HUD
        float prev = pText.getTextSize();
        pText.setTextSize(26f);
        c.drawText(debugText, dp(8), dp(28), pText);
        c.drawText(String.format("fps=%.0f  dt=%.3f", fps, dt), dp(8), dp(52), pText);
        pText.setTextSize(prev);

        // Aviso si no llegan eventos de sensor
        if (state == State.PLAY) {
            if (lastSensorNanos == 0 || (now - lastSensorNanos) > 1_500_000_000L) {
                drawCentered(c, "Sin eventos del sensor (1.5 s).", height * 0.60f, pWarn);
                drawCentered(c, "Prueba mover fuerte o reinicia el teléfono.", height * 0.66f, pWarn);
            }
        }

        postInvalidateOnAnimation();
    }

    private void stepPhysics(float dt) {
        ballVX += (smoothAx * accelScale) * dt;
        ballVY += (smoothAy * accelScale) * dt;

        ballX += ballVX * dt;
        ballY += ballVY * dt;

        ballVX *= damping;
        ballVY *= damping;

        if (ballX < ballR) { ballX = ballR; ballVX *= bounce; vibrate(8); }
        if (ballX > width - ballR) { ballX = width - ballR; ballVX *= bounce; vibrate(8); }
        if (ballY < ballR) { ballY = ballR; ballVY *= bounce; vibrate(8); }
        if (ballY > height - ballR) { ballY = height - ballR; ballVY *= bounce; vibrate(8); }

        float dx = ballX - goalX;
        float dy = ballY - goalY;
        float rr = (ballR + goalR);
        if (dx*dx + dy*dy <= rr*rr) {
            state = State.WIN;
            vibrate(60);
        }
    }

    private void drawBall(Canvas c) { c.drawCircle(ballX, ballY, ballR, pBall); }
    private void drawGoal(Canvas c) { c.drawCircle(goalX, goalY, goalR, pGoal); }

    private void drawCentered(Canvas c, String text, float y, Paint p) {
        float w = p.measureText(text);
        c.drawText(text, (width - w) / 2f, y, p);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private int getRotationSafe() {
        if (getDisplay() != null) return getDisplay().getRotation();
        return Surface.ROTATION_0;
    }

    private void vibrate(int ms) {
        if (vibrator == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(ms);
            }
        } catch (Exception ignored) {}
    }

    // NUDGE táctil para verificar física aunque no haya sensor:
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_DOWN) return true;

        if (state == State.START) {
            resetGame();
            state = State.PLAY;
            return true;
        } else if (state == State.WIN) {
            resetGame();
            state = State.START;
            return true;
        }

        if (state == State.PLAY) {
            float x = event.getX(), y = event.getY();
            float cx = width / 2f, cy = height / 2f;

            float kick = 800f; // impulso táctil
            if (x < cx - dp(60)) ballVX -= kick;
            if (x > cx + dp(60)) ballVX += kick;
            if (y < cy - dp(60)) ballVY += kick;
            if (y > cy + dp(60)) ballVY -= kick;
        }
        return true;
    }
}
