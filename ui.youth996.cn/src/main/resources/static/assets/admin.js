(function () {
  'use strict';

  var STORAGE_KEY = 'youth-ui-admin-token';

  Vue.component('rich-editor', {
    props: {
      value: { type: String, default: '' },
      placeholder: { type: String, default: '请输入内容…' }
    },
    template: '<div class="rich-editor"><div ref="editor"></div></div>',
    mounted: function () {
      var vm = this;
      this.quill = new Quill(this.$refs.editor, {
        theme: 'snow',
        placeholder: this.placeholder,
        modules: {
          toolbar: [
            ['bold', 'italic', 'underline', 'strike'],
            [{ header: [2, 3, 4, false] }],
            [{ list: 'ordered' }, { list: 'bullet' }],
            ['blockquote', 'link'],
            ['clean']
          ]
        }
      });
      if (this.value) {
        this.quill.clipboard.dangerouslyPasteHTML(this.value);
      }
      this.quill.on('text-change', function () {
        var html = vm.quill.root.innerHTML;
        vm.$emit('input', html === '<p><br></p>' ? '' : html);
      });
    },
    beforeDestroy: function () {
      this.quill = null;
    }
  });

  var http = axios.create({
    baseURL: '/api/admin',
    timeout: 12000
  });

  http.interceptors.request.use(function (config) {
    var token = localStorage.getItem(STORAGE_KEY);
    if (token) {
      config.headers['X-Admin-Token'] = token;
    }
    return config;
  });

  http.interceptors.response.use(
    function (response) {
      return response;
    },
    function (error) {
      var url = (error.config && error.config.url) || '';
      if (error.response && error.response.status === 401 && !/\/login$/.test(url)) {
        localStorage.removeItem(STORAGE_KEY);
        window.location.reload();
      }
      return Promise.reject(error);
    }
  );

  function todayString() {
    var now = new Date();
    var month = String(now.getMonth() + 1).padStart(2, '0');
    var day = String(now.getDate()).padStart(2, '0');
    return now.getFullYear() + '-' + month + '-' + day;
  }

  function emptyVersionForm() {
    return {
      platform: 'CAR',
      versionName: '',
      versionCode: null,
      fileSize: '',
      downloadUrl: '',
      changelogHtml: '',
      publishedAt: todayString()
    };
  }

  new Vue({
    el: '#app',
    data: {
      token: localStorage.getItem(STORAGE_KEY) || '',
      loginForm: { username: '', password: '' },
      loginError: '',
      loggingIn: false,
      tab: 'settings',
      tabs: [
        { key: 'settings', label: '基础设置', code: '01' },
        { key: 'contents', label: '页面内容', code: '02' },
        { key: 'versions', label: '版本管理', code: '03' }
      ],
      settings: {
        siteName: '',
        slogan: '',
        heroBadge: '',
        githubUrl: '',
        issueUrl: '',
        downloadUrl: '',
        footerText: '',
        copyright: ''
      },
      contents: [],
      versions: [],
      loading: false,
      savingSettings: false,
      savingContent: false,
      savingVersion: false,
      contentModal: { open: false, key: '', title: '', html: '' },
      versionModal: { open: false, id: null, form: emptyVersionForm() },
      toast: { message: '', type: 'success' },
      toastTimer: null
    },
    computed: {
      activeTabMeta: function () {
        var current = this.tab;
        return this.tabs.filter(function (item) {
          return item.key === current;
        })[0] || this.tabs[0];
      }
    },
    methods: {
      messageFrom: function (error, fallback) {
        if (error && error.response && error.response.data && error.response.data.message) {
          return error.response.data.message;
        }
        return fallback;
      },
      showToast: function (message, type) {
        this.toast = { message: message, type: type || 'success' };
        clearTimeout(this.toastTimer);
        var vm = this;
        this.toastTimer = setTimeout(function () {
          vm.toast = { message: '', type: 'success' };
        }, 3200);
      },
      login: async function () {
        if (!this.loginForm.username || !this.loginForm.password) {
          this.loginError = '请输入账号和密码';
          return;
        }
        this.loggingIn = true;
        this.loginError = '';
        try {
          var response = await http.post('/login', this.loginForm);
          this.token = response.data.token;
          localStorage.setItem(STORAGE_KEY, this.token);
          await this.fetchAll();
        } catch (error) {
          this.loginError = this.messageFrom(error, '登录失败，请检查账号密码');
        } finally {
          this.loggingIn = false;
        }
      },
      logout: async function () {
        try {
          await http.post('/logout');
        } catch (error) {
          // ignore
        }
        this.token = '';
        localStorage.removeItem(STORAGE_KEY);
        this.contents = [];
        this.versions = [];
        this.contentModal = { open: false, key: '', title: '', html: '' };
        this.versionModal = { open: false, id: null, form: emptyVersionForm() };
        document.body.style.overflow = '';
      },
      fetchAll: async function () {
        this.loading = true;
        try {
          var responses = await Promise.all([
            http.get('/settings'),
            http.get('/contents'),
            http.get('/versions')
          ]);
          this.settings = responses[0].data;
          this.contents = responses[1].data;
          this.versions = responses[2].data;
        } catch (error) {
          this.showToast(this.messageFrom(error, '站点数据加载失败'), 'error');
        } finally {
          this.loading = false;
        }
      },
      saveSettings: async function () {
        this.savingSettings = true;
        try {
          var response = await http.put('/settings', this.settings);
          this.settings = response.data;
          this.showToast('站点设置已保存');
        } catch (error) {
          this.showToast(this.messageFrom(error, '保存失败'), 'error');
        } finally {
          this.savingSettings = false;
        }
      },
      excerpt: function (html) {
        var holder = document.createElement('div');
        holder.innerHTML = html || '';
        var text = (holder.textContent || '').replace(/\s+/g, ' ').trim();
        if (!text) {
          return '暂无内容';
        }
        return text.length > 130 ? text.slice(0, 130) + '…' : text;
      },
      openContent: function (content) {
        this.contentModal = {
          open: true,
          key: content.key,
          title: content.title,
          html: content.html || ''
        };
        document.body.style.overflow = 'hidden';
      },
      closeContent: function () {
        this.contentModal = { open: false, key: '', title: '', html: '' };
        document.body.style.overflow = '';
      },
      saveContent: async function () {
        var modal = this.contentModal;
        if (!modal.title || !modal.title.trim()) {
          this.showToast('请填写区块标题', 'error');
          return;
        }
        this.savingContent = true;
        try {
          var response = await http.put('/contents/' + encodeURIComponent(modal.key), {
            title: modal.title.trim(),
            contentHtml: modal.html
          });
          var updated = response.data;
          this.contents = this.contents.map(function (item) {
            return item.key === updated.key ? updated : item;
          });
          this.closeContent();
          this.showToast('页面内容已保存');
        } catch (error) {
          this.showToast(this.messageFrom(error, '保存失败'), 'error');
        } finally {
          this.savingContent = false;
        }
      },
      openVersion: function (version) {
        var form;
        if (version) {
          form = {
            platform: version.platform,
            versionName: version.versionName,
            versionCode: version.versionCode,
            fileSize: version.fileSize || '',
            downloadUrl: version.downloadUrl || '',
            changelogHtml: version.changelogHtml || '',
            publishedAt: version.publishedAt || todayString()
          };
        } else {
          form = emptyVersionForm();
        }
        this.versionModal = {
          open: true,
          id: version ? version.id : null,
          form: form
        };
        document.body.style.overflow = 'hidden';
      },
      closeVersion: function () {
        this.versionModal = { open: false, id: null, form: emptyVersionForm() };
        document.body.style.overflow = '';
      },
      saveVersion: async function () {
        var modal = this.versionModal;
        if (!modal.form.versionName || !modal.form.versionName.trim()) {
          this.showToast('请填写版本号', 'error');
          return;
        }
        var payload = {
          platform: modal.form.platform,
          versionName: modal.form.versionName.trim(),
          versionCode: modal.form.versionCode === '' || modal.form.versionCode === null || modal.form.versionCode === undefined
            ? null
            : Number(modal.form.versionCode),
          fileSize: modal.form.fileSize,
          downloadUrl: modal.form.downloadUrl,
          changelogHtml: modal.form.changelogHtml,
          publishedAt: modal.form.publishedAt || null
        };
        this.savingVersion = true;
        try {
          if (modal.id) {
            await http.put('/versions/' + modal.id, payload);
          } else {
            await http.post('/versions', payload);
          }
          var response = await http.get('/versions');
          this.versions = response.data;
          this.closeVersion();
          this.showToast(modal.id ? '版本已更新' : '版本已发布');
        } catch (error) {
          this.showToast(this.messageFrom(error, '保存失败'), 'error');
        } finally {
          this.savingVersion = false;
        }
      },
      removeVersion: async function (version) {
        if (!window.confirm('确定删除 v' + version.versionName + ' 吗？删除后不可恢复。')) {
          return;
        }
        try {
          await http.delete('/versions/' + version.id);
          this.versions = this.versions.filter(function (item) {
            return item.id !== version.id;
          });
          this.showToast('版本已删除');
        } catch (error) {
          this.showToast(this.messageFrom(error, '删除失败'), 'error');
        }
      }
    },
    mounted: function () {
      if (this.token) {
        this.fetchAll();
      }
    },
    beforeDestroy: function () {
      clearTimeout(this.toastTimer);
    }
  });
})();
