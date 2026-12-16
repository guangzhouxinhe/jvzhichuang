import { type ReactNode, useEffect, useRef, useState } from 'react';
import './auth-brand.css';

const HAVE_CURRENT_DATA = 2;

const loginVideoSrc = '/media/auth-background-h264.mp4';

const hasVideoFrame = (video: HTMLVideoElement) =>
  !video.error &&
  video.readyState >= HAVE_CURRENT_DATA &&
  video.videoWidth > 0 &&
  video.videoHeight > 0;

type AuthPageLayoutProps = {
  children: ReactNode;
};

const AuthPageLayout = ({ children }: AuthPageLayoutProps) => {
  const [videoReady, setVideoReady] = useState(false);
  const videoRef = useRef<HTMLVideoElement>(null);

  useEffect(() => {
    const video = videoRef.current;
    // Cached/pre-rendered media can become ready before React receives loadeddata.
    if (video && hasVideoFrame(video)) {
      setVideoReady(true);
    }
  }, []);

  return (
    <div
      className="flow-auth"
      style={{
        minHeight: '100vh',
        display: 'grid',
        overflow: 'hidden',
        background: 'var(--app-color-bg-layout)',
      }}
    >
      <div
        style={{
          position: 'relative',
          minHeight: '100vh',
          overflow: 'hidden',
          background: '#171923',
        }}
      >
        <div
          aria-hidden={videoReady}
          data-testid="login-background-fallback"
          style={{
            position: 'absolute',
            inset: 0,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            background: '#171923',
            opacity: videoReady ? 0 : 1,
            transition: 'opacity 320ms ease',
          }}
        >
          <img
            alt=""
            src="/juxiaozhu-mark.png"
            style={{ width: 160, maxWidth: '42%', height: 'auto' }}
          />
        </div>
        <video
          ref={videoRef}
          autoPlay
          data-testid="login-background-video"
          loop
          muted
          onError={() => setVideoReady(false)}
          onLoadedData={(event) => setVideoReady(hasVideoFrame(event.currentTarget))}
          onCanPlay={(event) => setVideoReady(hasVideoFrame(event.currentTarget))}
          onPlaying={(event) => setVideoReady(hasVideoFrame(event.currentTarget))}
          playsInline
          preload="auto"
          src={loginVideoSrc}
          style={{
            width: '100%',
            height: '100%',
            objectFit: 'cover',
            display: 'block',
            opacity: videoReady ? 1 : 0,
            transition: 'opacity 320ms ease',
          }}
        >
          <source src={loginVideoSrc} type="video/mp4" />
        </video>
      </div>

      <main
        style={{
          position: 'relative',
          minHeight: '100dvh',
          display: 'flex',
          flexDirection: 'column',
          alignItems: 'center',
          minWidth: 0,
          padding: '48px clamp(20px, 5%, 72px) 24px',
        }}
      >
        <section
          style={{
            width: 455,
            maxWidth: '100%',
            margin: 'auto 0',
          }}
        >
          <div className="auth-brand">
            <img
              className="auth-brand__mark"
              src="/juxiaozhu-mark.png"
              width={92}
              height={92}
              alt=""
            />
            <p className="auth-brand__wordmark">剧小助</p>
          </div>
          {children}
        </section>

        <footer
          style={{
            marginTop: 24,
            color: '#a0a3ad',
            fontSize: 12,
            lineHeight: 1.5,
            textAlign: 'center',
            textWrap: 'balance',
          }}
        >
          粤ICP备2025509471号-2&nbsp;&nbsp; |
          &nbsp;&nbsp;广州新禾文化创意有限公司&nbsp;&nbsp; |
          &nbsp;&nbsp;Copyright © 2026 广州新禾文化创意有限公司. All rights
          reserved.
        </footer>
      </main>
    </div>
  );
};

export default AuthPageLayout;
