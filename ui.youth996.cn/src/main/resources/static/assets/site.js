(function () {
  'use strict';

  new Vue({
    el: '#app',
    data: {
      settings: {},
      contents: [],
      versions: [],
      versionTab: 'CAR',
      activeShot: null,
      loaded: false,
      loadError: '',
      scrolled: false,
      screenshots: [
        {
          src: '/images/desktop-home.jpg',
          title: '桌面主页',
          caption: '地图、音乐、车况同屏，状态栏与任务栏全局可用'
        },
        {
          src: '/images/desktop-map-music.jpg',
          title: '导航 + 音乐双栏',
          caption: '高德地图与 QQ 音乐卡片并排'
        },
        {
          src: '/images/layout-three-wait-cast.jpg',
          title: '三栏布局 · 等待投屏',
          caption: '中间栏等待手机连接'
        },
        {
          src: '/images/layout-three-casting.jpg',
          title: '三栏布局 · 投屏中',
          caption: '手机画面实时显示在桌面卡片'
        },
        {
          src: '/images/settings-theme.jpg',
          title: '主题壁纸',
          caption: '内置壁纸、相册图片与视频动态壁纸'
        }
      ]
    },
    computed: {
      downloadLink: function () {
        if (this.settings.downloadUrl) {
          return this.settings.downloadUrl;
        }
        var latest = this.versions.filter(function (item) {
          return item.platform === 'CAR' && item.downloadUrl;
        })[0];
        return latest ? latest.downloadUrl : (this.settings.githubUrl || '#');
      },
      filteredVersions: function () {
        var tab = this.versionTab;
        return this.versions.filter(function (item) {
          return item.platform === tab;
        });
      },
      repoHost: function () {
        var url = this.settings.githubUrl;
        if (!url) {
          return 'gitee.com';
        }
        try {
          return new URL(url).host;
        } catch (e) {
          return url.replace(/^https?:\/\//, '').split('/')[0];
        }
      }
    },
    methods: {
      content: function (key) {
        var item = this.contents.filter(function (entry) {
          return entry.key === key;
        })[0];
        return item ? item.html : '';
      },
      title: function (key, fallback) {
        var item = this.contents.filter(function (entry) {
          return entry.key === key;
        })[0];
        return item && item.title ? item.title : fallback;
      },
      countByPlatform: function (platform) {
        return this.versions.filter(function (item) {
          return item.platform === platform;
        }).length;
      },
      openLightbox: function (shot) {
        this.activeShot = shot;
        document.body.style.overflow = 'hidden';
      },
      closeLightbox: function () {
        if (!this.activeShot) {
          return;
        }
        this.activeShot = null;
        document.body.style.overflow = '';
      },
      handleKey: function (event) {
        if (event.key === 'Escape') {
          this.closeLightbox();
        }
      },
      handleScroll: function () {
        this.scrolled = window.scrollY > 12;
      },
      // 切换端后直接让新列表显现，避免重建的节点没被观察器捕捉而一直透明
      revealVersionItems: function () {
        var items = this.$el.querySelectorAll('.version-item');
        items.forEach(function (el, index) {
          setTimeout(function () {
            el.classList.add('is-visible');
          }, index * 40);
        });
      },
      initReveal: function () {
        if (!('IntersectionObserver' in window)) {
          document.querySelectorAll('.reveal').forEach(function (el) {
            el.classList.add('is-visible');
          });
          return;
        }
        if (!this.revealObserver) {
          this.revealObserver = new IntersectionObserver(function (entries) {
            entries.forEach(function (entry) {
              if (entry.isIntersecting) {
                entry.target.classList.add('is-visible');
                this.unobserve(entry.target);
              }
            });
          }, { threshold: 0.12, rootMargin: '0px 0px -40px 0px' });
        }
        var observer = this.revealObserver;
        document.querySelectorAll('.reveal:not(.is-visible)').forEach(function (el) {
          observer.observe(el);
        });
      },
      loadData: async function () {
        try {
          var responses = await Promise.all([
            axios.get('/api/site', { timeout: 8000 }),
            axios.get('/api/versions', { timeout: 8000 })
          ]);
          var site = responses[0].data || {};
          this.settings = site.settings || {};
          this.contents = site.contents || [];
          this.versions = responses[1].data || [];
          document.title = (this.settings.siteName || '轻语桌面') + ' · ' + (this.settings.slogan || '开源 Android 车机桌面');
        } catch (error) {
          this.loadError = '内容加载失败，请稍后刷新重试。';
        } finally {
          this.loaded = true;
          var vm = this;
          this.$nextTick(function () {
            vm.initReveal();
          });
        }
      }
    },
    watch: {
      // 切换车机端 / 手机端会重建版本列表，需要重新显现
      versionTab: function () {
        var vm = this;
        this.$nextTick(function () {
          vm.revealVersionItems();
          vm.initReveal();
        });
      }
    },
    mounted: function () {
      document.body.classList.add('reveal-ready');
      this.handleScroll();
      window.addEventListener('scroll', this.handleScroll, { passive: true });
      window.addEventListener('keydown', this.handleKey);
      this.loadData();
    },
    beforeDestroy: function () {
      window.removeEventListener('scroll', this.handleScroll);
      window.removeEventListener('keydown', this.handleKey);
    }
  });
})();
