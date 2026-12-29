using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Forms;

// Built with the .NET Framework compiler included with Windows.
internal static class ParkingLauncher
{
    static readonly string Root = AppDomain.CurrentDomain.BaseDirectory;
    internal static readonly string Log = Path.Combine(Root, ".runtime", "start-service.log");
    static readonly string Wsl = Path.Combine(Environment.SystemDirectory, "wsl.exe");
    const string Script = @"deploy\scripts\start-local.sh";
    const string Command = "-d Ubuntu -u root --exec bash deploy/scripts/start-local.sh";
    static readonly Dictionary<string, string> Errors = new Dictionary<string, string> {
        {"ENV", "缺少项目 .env，请恢复原有配置文件。"},
        {"DOCKER", "Ubuntu 中的 Docker 无法启动，请检查 Docker 服务。"},
        {"CONFIG", "请检查 Docker Compose 版本、.env 和部署配置。"},
        {"VOLUME", "找不到原 MySQL 数据卷。为保护数据，未创建新数据库。"},
        {"PORT", "服务端口已被占用，请检查是否启动了其他实例。"},
        {"IMAGE", "本机缺少镜像，请按项目说明重新构建应用镜像。"},
        {"COMPOSE", "Docker Compose 启动失败，请检查服务配置。"},
        {"mysql", "MySQL 未就绪，请检查数据库服务。"},
        {"redis", "Redis 未就绪，请检查缓存服务。"},
        {"mosquitto", "MQTT 未就绪，请检查 Mosquitto 服务。"},
        {"parking-server", "停车后端未就绪，请检查 parking-server 日志。"},
        {"parking-admin", "管理后台未就绪，请检查 parking-admin 日志。"}
    };

    [STAThread]
    static int Main(string[] args)
    {
        bool silent = Array.IndexOf(args, "--no-browser") >= 0;
        bool first;
        using (var instance = new Mutex(true, @"Local\MRParking.Start", out first))
        {
            if (!first) return 0;
            if (silent) return Run(null) ? 0 : 1;
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            using (var window = new StartupWindow())
            {
                Application.Run(window);
                return window.Succeeded ? 0 : 1;
            }
        }
    }

    internal static bool Run(Action<int, string> update)
    {
        Action<int, string> report = delegate(int progress, string message) {
            try {
                File.AppendAllText(Log, DateTime.Now.ToString("HH:mm:ss  ") + message + Environment.NewLine, Encoding.UTF8);
            } catch (IOException) { } catch (UnauthorizedAccessException) { }
            if (update != null) update(progress, message);
        };
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(Log));
            File.WriteAllText(Log, DateTime.Now.ToString("yyyy-MM-dd") + Environment.NewLine, Encoding.UTF8);
            if (!File.Exists(Path.Combine(Root, Script)))
                throw new ApplicationException("请将启动工具放在 mr-parking 目录，桌面请使用快捷方式。");
            if (!File.Exists(Wsl)) throw new ApplicationException("找不到 Windows 的 WSL 组件。");
            report(10, "正在启动 Ubuntu 和 Docker");
            string error = null;
            bool done = false, subscribed = false;
            int admin = 0, backend = 0;
            var start = WslCommand("");
            start.RedirectStandardOutput = start.RedirectStandardError = true;
            using (var process = new Process { StartInfo = start })
            {
                // Only recognize fixed progress messages. Do not copy Docker logs or secrets.
                process.ErrorDataReceived += delegate { };
                process.OutputDataReceived += delegate(object sender, DataReceivedEventArgs e) {
                    string line = e.Data ?? "";
                    if (line == "START") report(35, "正在启动数据库、缓存、MQTT 和前后端");
                    if (line == "HEALTHY") report(70, "5 个服务均已通过健康检查");
                    if (line == "SUBSCRIBED") subscribed = true;
                    if (line == "DONE") done = true;
                    if (line.StartsWith("ERROR ")) Errors.TryGetValue(line.Substring(6), out error);
                    if (line.StartsWith("PORTS ")) {
                        string[] ports = line.Split(' ');
                        if (ports.Length == 3) {
                            int.TryParse(ports[1], out admin);
                            int.TryParse(ports[2], out backend);
                        }
                    }
                };
                process.Start();
                process.BeginOutputReadLine();
                process.BeginErrorReadLine();
                if (!process.WaitForExit(270000)) {
                    process.Kill();
                    throw new ApplicationException("启动超时，请检查 Ubuntu 和 Docker 后重试。");
                }
                process.WaitForExit(); // drain asynchronous output
                if (error != null) throw new ApplicationException(error);
                if (process.ExitCode != 0 || !done)
                    throw new ApplicationException("启动中断，请检查 WSL Ubuntu、Docker 和项目路径。");
            }
            if (admin < 1 || admin > 65535 || backend < 1 || backend > 65535)
                throw new ApplicationException("无法读取管理后台或后端端口映射。");
            using (var hold = Process.Start(WslCommand(" hold")))
            {
                // 73 means another launcher already holds the single WSL session.
                if (hold.WaitForExit(1500) && hold.ExitCode != 73)
                    throw new ApplicationException("无法保持 WSL 会话，请检查 Ubuntu 和 flock。");
            }
            report(80, subscribed ? "已确认设备 MQTT 订阅" : "未确认设备订阅，请查看后台 MQTT 配置");
            string url = "http://127.0.0.1:" + admin + "/";
            report(90, "正在检查登录页和后台接口");
            CheckWeb(url, backend);
            report(98, "管理后台可访问  " + url);
            if (update != null) {
                try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); }
                catch { throw new ApplicationException("服务已启动，请手动访问 " + url); }
            }
            report(100, subscribed ? "服务已就绪  " + url : "后台已就绪，请核对 MQTT 订阅状态");
            return true;
        }
        catch (Exception ex)
        {
            report(-1, ex is ApplicationException ? ex.Message : "启动失败，请检查运行环境和目录权限（" + ex.GetType().Name + "）");
            return false;
        }
    }

    static ProcessStartInfo WslCommand(string suffix)
    {
        return new ProcessStartInfo(Wsl, Command + suffix) {
            WorkingDirectory = Root, UseShellExecute = false, CreateNoWindow = true
        };
    }

    static string Get(string url)
    {
        var request = (HttpWebRequest)WebRequest.Create(url);
        request.Proxy = null;
        request.AllowAutoRedirect = false;
        request.Timeout = request.ReadWriteTimeout = 3000;
        using (var response = (HttpWebResponse)request.GetResponse())
        using (var reader = new StreamReader(response.GetResponseStream()))
        {
            if (response.StatusCode != HttpStatusCode.OK) throw new InvalidDataException();
            return reader.ReadToEnd();
        }
    }

    static void CheckWeb(string url, int port)
    {
        var json = new JavaScriptSerializer();
        var elapsed = Stopwatch.StartNew();
        string checking = "";
        while (elapsed.Elapsed.TotalSeconds < 40)
        {
            try {
                checking = "后端健康接口";
                var status = json.Deserialize<Dictionary<string, object>>(Get("http://127.0.0.1:" + port + "/actuator/health"));
                if (!status.ContainsKey("status") || !Equals(status["status"], "UP")) throw new InvalidDataException();
                checking = "登录页面";
                if (!Get(url + "login").Contains("id=\"app\"")) throw new InvalidDataException();
                checking = "管理后台到后端的接口";
                var tenant = json.Deserialize<Dictionary<string, object>>(Get(url + "admin-api/system/tenant/get-id-by-name?name=" +
                                                                             Uri.EscapeDataString("展跃智能")));
                if (tenant.ContainsKey("code") && Equals(tenant["code"], 0)) return;
            } catch (WebException e) { if (e.Response != null) e.Response.Close(); }
              catch (IOException) { }
              catch (InvalidDataException) { }
              catch (ArgumentException) { }
            Thread.Sleep(1800);
        }
        throw new ApplicationException(checking + "未就绪，请检查本机端口转发后重试。");
    }
}

internal sealed class StartupWindow : Form
{
    readonly Label state = new Label();
    readonly Label message = new Label();
    readonly Label hint = new Label();
    readonly Panel progress = new Panel();
    readonly Button retry = new Button();
    readonly Button log = new Button();
    readonly Color blue = Color.FromArgb(27, 92, 188);
    public bool Succeeded { get; private set; }

    public StartupWindow()
    {
        Text = "展跃智能智慧停车";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        StartPosition = FormStartPosition.CenterScreen;
        FormBorderStyle = FormBorderStyle.FixedSingle;
        MaximizeBox = false;
        BackColor = Color.White;
        Font = new Font("Microsoft YaHei UI", 10);
        ClientSize = new Size(502, 256);
        var mark = new Label { Text = "ZY", BackColor = blue, ForeColor = Color.White, TextAlign = ContentAlignment.MiddleCenter,
                               Font = new Font("Segoe UI", 13, FontStyle.Bold), Bounds = new Rectangle(28, 26, 46, 46) };
        var title = new Label { Text = Text, Font = new Font(Font.FontFamily, 15, FontStyle.Bold),
                                ForeColor = Color.FromArgb(18, 41, 72), Bounds = new Rectangle(84, 32, 380, 36) };
        state.SetBounds(26, 94, 450, 26);
        state.Font = new Font(Font, FontStyle.Bold);
        message.SetBounds(26, 123, 450, 43);
        message.ForeColor = Color.FromArgb(55, 76, 98);
        var track = new Panel { Bounds = new Rectangle(29, 169, 444, 6), BackColor = Color.FromArgb(229, 237, 248) };
        progress.Dock = DockStyle.Left;
        track.Controls.Add(progress);
        hint.SetBounds(26, 204, 455, 30);
        hint.ForeColor = Color.FromArgb(90, 108, 127);
        retry.SetBounds(379, 197, 94, 36);
        retry.Text = "重新启动";
        retry.Click += delegate { BeginLaunch(); };
        log.SetBounds(255, 197, 112, 36);
        log.Text = "查看启动记录";
        log.Click += delegate { Process.Start("notepad.exe", "\"" + ParkingLauncher.Log + "\""); };
        Controls.AddRange(new Control[] { mark, title, state, message, track, hint, retry, log });
        Shown += delegate { BeginLaunch(); };
    }

    async void BeginLaunch()
    {
        retry.Visible = log.Visible = false;
        hint.Visible = true;
        hint.Text = "就绪后会自动打开管理后台，请稍候。";
        state.Text = "正在启动停车服务";
        progress.Width = 0;
        state.ForeColor = progress.BackColor = blue;
        Action<int,string> render = (step, text) => {
            if (IsDisposed || !IsHandleCreated) return;
            BeginInvoke((Action)delegate {
                message.Text = text;
                if (step >= 0) progress.Width = progress.Parent.Width * step / 100;
            });
        };
        Succeeded = await Task.Run(() => ParkingLauncher.Run(render));
        if (!Succeeded) {
            state.Text = "启动检查未通过";
            state.ForeColor = progress.BackColor = Color.Firebrick;
            hint.Visible = false;
            log.Visible = File.Exists(ParkingLauncher.Log);
            retry.Visible = true;
            return;
        }
        state.Text = "管理后台已打开";
        progress.BackColor = state.ForeColor = Color.FromArgb(13, 125, 95);
        hint.Text = "此窗口即将自动关闭，服务会继续运行。";
        await Task.Delay(3000);
        if (!IsDisposed) Close();
    }
}
