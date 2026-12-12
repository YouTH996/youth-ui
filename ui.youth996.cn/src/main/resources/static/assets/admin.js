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
        { key: 'versions', label: '版本管理', code: '03' },
        { key: 'chat', label: '群聊消息', code: '04' },
        { key: 'users', label: '用户管理', code: '05' },
        { key: 'moderation', label: '违禁词', code: '06' }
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
      chatRooms: [],
      chatMessages: [],
      chatTotal: 0,
      chatPages: 0,
      chatPage: 0,
      chatPageSize: 20,
      chatRoomId: '',
      chatKeyword: '',
      chatLoading: false,
      chatUsers: [],
      usersTotal: 0,
      usersPages: 0,
      usersPage: 0,
      usersPageSize: 20,
      usersKeyword: '',
      usersBanned: '',
      usersLoading: false,
      bannedWords: [],
      bannedWordInput: '',
      bannedWordsLoading: false,
      bannedWordSaving: false,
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
      },
      chatPageCount: function () {
        return Math.max(this.chatPages, 1);
      },
      usersPageCount: function () {
        return Math.max(this.usersPages, 1);
      }
    },
    watch: {
      tab: function (value) {
        if (value === 'chat' && this.token) {
          this.loadChatMessages();
        }
        if (value === 'users' && this.token) {
          this.loadChatUsers();
        }
        if (value === 'moderation' && this.token) {
          this.loadBannedWords();
        }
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
        this.chatRooms = [];
        this.chatMessages = [];
        this.chatTotal = 0;
        this.chatPages = 0;
        this.chatPage = 0;
        this.chatUsers = [];
        this.usersTotal = 0;
        this.usersPages = 0;
        this.usersPage = 0;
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
            http.get('/versions'),
            http.get('/chat/rooms')
          ]);
          this.settings = responses[0].data;
          this.contents = responses[1].data;
          this.versions = responses[2].data;
          this.chatRooms = responses[3].data;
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
      },
      searchChatMessages: function () {
        this.chatPage = 0;
        this.loadChatMessages();
      },
      prevChatPage: function () {
        if (this.chatPage <= 0) {
          return;
        }
        this.chatPage -= 1;
        this.loadChatMessages();
      },
      nextChatPage: function () {
        if (this.chatPage + 1 >= this.chatPages) {
          return;
        }
        this.chatPage += 1;
        this.loadChatMessages();
      },
      loadChatMessages: async function () {
        if (!this.token) {
          return;
        }
        this.chatLoading = true;
        try {
          var params = { page: this.chatPage, size: this.chatPageSize };
          if (this.chatRoomId !== '' && this.chatRoomId !== null && this.chatRoomId !== undefined) {
            params.roomId = this.chatRoomId;
          }
          if (this.chatKeyword) {
            params.keyword = this.chatKeyword;
          }
          var response = await http.get('/chat/messages', { params: params });
          this.chatMessages = response.data.items || [];
          this.chatTotal = response.data.total || 0;
          this.chatPages = response.data.pages || 0;
          this.chatPage = response.data.page || 0;
        } catch (error) {
          this.showToast(this.messageFrom(error, '群聊消息加载失败'), 'error');
        } finally {
          this.chatLoading = false;
        }
      },
      removeChatMessage: async function (message) {
        if (!window.confirm('确定删除 ' + message.nickname + ' 的这条消息吗？删除后不可恢复，线上会同步移除。')) {
          return;
        }
        try {
          await http.delete('/chat/messages/' + message.id);
          this.showToast('消息已删除');
          if (this.chatMessages.length === 1 && this.chatPage > 0) {
            this.chatPage -= 1;
          }
          await this.loadChatMessages();
        } catch (error) {
          this.showToast(this.messageFrom(error, '删除失败'), 'error');
        }
      },
      chatPreview: function (message) {
        if (message.recalled) {
          return '消息已撤回';
        }
        if (message.contentType === 'IMAGE') {
          return '[图片]';
        }
        if (message.contentType === 'FILE') {
          try {
            var file = JSON.parse(message.content);
            return '[文件] ' + (file.name || '未命名文件');
          } catch (error) {
            return '[文件]';
          }
        }
        var text = (message.content || '').replace(/\s+/g, ' ').trim();
        return text.length > 100 ? text.slice(0, 100) + '…' : text;
      },
      chatTypeLabel: function (type) {
        if (type === 'IMAGE') {
          return '图片';
        }
        if (type === 'FILE') {
          return '文件';
        }
        return '文本';
      },
      formatChatTime: function (value) {
        if (!value) {
          return '—';
        }
        var date = new Date(value);
        if (isNaN(date.getTime())) {
          return value;
        }
        return date.toLocaleString('zh-CN', { hour12: false });
      },
      searchChatUsers: function () {
        this.usersPage = 0;
        this.loadChatUsers();
      },
      prevUsersPage: function () {
        if (this.usersPage <= 0) {
          return;
        }
        this.usersPage -= 1;
        this.loadChatUsers();
      },
      nextUsersPage: function () {
        if (this.usersPage + 1 >= this.usersPages) {
          return;
        }
        this.usersPage += 1;
        this.loadChatUsers();
      },
      loadBannedWords: async function () {
        if (!this.token) {
          return;
        }
        this.bannedWordsLoading = true;
        try {
          var response = await http.get('/chat/banned-words');
          this.bannedWords = response.data || [];
        } catch (error) {
          this.showToast(this.messageFrom(error, '违禁词加载失败'), 'error');
        } finally {
          this.bannedWordsLoading = false;
        }
      },
      addBannedWord: async function () {
        var word = (this.bannedWordInput || '').trim();
        if (word.length < 2) {
          this.showToast('违禁词至少 2 个字符', 'error');
          return;
        }
        this.bannedWordSaving = true;
        try {
          var response = await http.post('/chat/banned-words', { word: word });
          this.bannedWords.unshift(response.data);
          this.bannedWordInput = '';
          this.showToast('已添加违禁词：' + response.data.word, 'success');
        } catch (error) {
          this.showToast(this.messageFrom(error, '添加失败'), 'error');
        } finally {
          this.bannedWordSaving = false;
        }
      },
      removeBannedWord: async function (word) {
        if (!window.confirm('确定删除违禁词「' + word.word + '」吗？')) {
          return;
        }
        try {
          await http.delete('/chat/banned-words/' + word.id);
          this.bannedWords = this.bannedWords.filter(function (item) {
            return item.id !== word.id;
          });
          this.showToast('已删除', 'success');
        } catch (error) {
          this.showToast(this.messageFrom(error, '删除失败'), 'error');
        }
      },
      loadChatUsers: async function () {
        if (!this.token) {
          return;
        }
        this.usersLoading = true;
        try {
          var params = { page: this.usersPage, size: this.usersPageSize };
          if (this.usersKeyword) {
            params.keyword = this.usersKeyword;
          }
          if (this.usersBanned !== '') {
            params.banned = this.usersBanned === 'true';
          }
          var response = await http.get('/chat/users', { params: params });
          this.chatUsers = response.data.items || [];
          this.usersTotal = response.data.total || 0;
          this.usersPages = response.data.pages || 0;
          this.usersPage = response.data.page || 0;
        } catch (error) {
          this.showToast(this.messageFrom(error, '用户列表加载失败'), 'error');
        } finally {
          this.usersLoading = false;
        }
      },
      tagStyle: function (tag) {
        var text = String(tag || '');
        var hue = 0;
        for (var i = 0; i < text.length; i++) {
          hue = (hue * 31 + text.charCodeAt(i)) % 360;
        }
        return {
          color: 'hsl(' + hue + ', 85%, 74%)',
          borderColor: 'hsla(' + hue + ', 85%, 62%, .42)',
          background: 'hsla(' + hue + ', 85%, 62%, .14)'
        };
      },
      editUserTag: async function (user) {
        var input = window.prompt('为「' + user.nickname + '」设置标签（例如：开发者），留空可清除：', user.tag || '');
        if (input === null) {
          return;
        }
        try {
          await http.post('/chat/users/' + user.id + '/tag', { tag: input });
          this.showToast(input.trim() ? '标签已更新' : '标签已清除');
          await this.loadChatUsers();
        } catch (error) {
          this.showToast(this.messageFrom(error, '标签设置失败'), 'error');
        }
      },
      banChatUser: async function (user) {
        if (!window.confirm('确定封禁「' + user.nickname + '」吗？封禁后该用户会立即断开连接。')) {
          return;
        }
        try {
          await http.post('/chat/users/' + user.id + '/ban', { reason: '管理员封禁' });
          this.showToast('用户已封禁');
          await this.loadChatUsers();
        } catch (error) {
          this.showToast(this.messageFrom(error, '封禁失败'), 'error');
        }
      },
      unbanChatUser: async function (user) {
        if (!window.confirm('确定解封「' + user.nickname + '」吗？')) {
          return;
        }
        try {
          await http.post('/chat/users/' + user.id + '/unban');
          this.showToast('用户已解封');
          await this.loadChatUsers();
        } catch (error) {
          this.showToast(this.messageFrom(error, '解封失败'), 'error');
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
