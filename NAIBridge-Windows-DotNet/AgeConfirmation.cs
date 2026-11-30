using System.Drawing;
using System.Text.Json;

namespace NAIBridge;

internal static class AgeConfirmation
{
    private static readonly string StatePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "NAIBridgeWindows", "age-confirmation.json");
    private sealed record State(int Version, bool ConfirmedAdult, DateTimeOffset ConfirmedUtc);

    internal static bool IsAdult(DateTime birth, DateTime today) =>
        birth.Date <= today.Date.AddYears(-18) && birth.Date >= today.Date.AddYears(-130);

    private static bool HasCurrentConfirmation()
    {
        try
        {
            if (!File.Exists(StatePath)) return false;
            var state = JsonSerializer.Deserialize<State>(File.ReadAllText(StatePath));
            if (state is null || state.Version != 1 || !state.ConfirmedAdult) return false;
            var now = DateTimeOffset.UtcNow;
            return state.ConfirmedUtc <= now && now - state.ConfirmedUtc <= TimeSpan.FromDays(30);
        }
        catch { return false; }
    }

    internal static void Reset()
    {
        if (File.Exists(StatePath)) File.Delete(StatePath);
    }

    internal static bool ConfirmAccess()
    {
        if (HasCurrentConfirmation()) return true;

        using var form = new Form
        {
            Text = "NAI Bridge — Confirmation d’âge",
            StartPosition = FormStartPosition.CenterScreen,
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false, MinimizeBox = false,
            ClientSize = new Size(530, 325),
            Font = new Font("Segoe UI", 10F)
        };
        var grid = new TableLayoutPanel
        {
            Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 6, Padding = new Padding(18)
        };
        grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        for (int i = 0; i < 6; i++)
            grid.RowStyles.Add(new RowStyle(i == 4 ? SizeType.Percent : SizeType.AutoSize, i == 4 ? 100 : 0));
        grid.Controls.Add(new Label
        {
            Text = "Accès réservé aux personnes majeures (18+)",
            Font = new Font("Segoe UI", 13F, FontStyle.Bold),
            AutoSize = true
        }, 0, 0);
        grid.Controls.Add(new Label
        {
            Text = "Cette application donne accès à des sources réservées aux adultes. Indiquez votre date de naissance. Seul le statut de confirmation est conservé localement pendant 30 jours. Il s’agit d’une déclaration, pas d’une vérification d’identité.",
            AutoSize = true, MaximumSize = new Size(480, 0), Margin = new Padding(3, 10, 3, 12)
        }, 0, 1);
        var birth = new DateTimePicker
        {
            Format = DateTimePickerFormat.Short, ShowCheckBox = true,
            MinDate = DateTime.Today.AddYears(-130), MaxDate = DateTime.Today,
            Value = DateTime.Today, Checked = false, Width = 190
        };
        grid.Controls.Add(birth, 0, 2);
        var attest = new CheckBox
        {
            Text = "Je certifie avoir au moins 18 ans.", AutoSize = true,
            Margin = new Padding(3, 10, 3, 3)
        };
        grid.Controls.Add(attest, 0, 3);
        var status = new Label { AutoSize = true, ForeColor = Color.Firebrick };
        grid.Controls.Add(status, 0, 4);
        var buttons = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill };
        var accept = new Button { Text = "Confirmer", AutoSize = true, Enabled = false };
        var exit = new Button { Text = "Quitter", AutoSize = true, DialogResult = DialogResult.Cancel };
        buttons.Controls.Add(accept); buttons.Controls.Add(exit);
        grid.Controls.Add(buttons, 0, 5);
        form.Controls.Add(grid);
        form.CancelButton = exit;
        void Update()
        {
            bool adult = birth.Checked && IsAdult(birth.Value, DateTime.Today);
            accept.Enabled = adult && attest.Checked;
            status.Text = birth.Checked && !adult ? "Accès refusé : âge inférieur à 18 ans." : "";
        }
        birth.ValueChanged += (_, _) => Update();
        attest.CheckedChanged += (_, _) => Update();
        accept.Click += (_, _) =>
        {
            if (!birth.Checked || !IsAdult(birth.Value, DateTime.Today) || !attest.Checked) return;
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(StatePath)!);
                File.WriteAllText(StatePath, JsonSerializer.Serialize(new State(1, true, DateTimeOffset.UtcNow)));
                form.DialogResult = DialogResult.OK;
                form.Close();
            }
            catch (Exception ex)
            {
                status.Text = "Impossible d’enregistrer la confirmation : " + ex.Message;
            }
        };
        return form.ShowDialog() == DialogResult.OK;
    }
}
