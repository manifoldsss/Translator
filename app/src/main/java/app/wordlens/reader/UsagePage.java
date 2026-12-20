package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.text.InputType;
import android.widget.*;
import java.math.BigDecimal;
import java.math.RoundingMode;

final class UsagePage {
    /** 开箱可用的参考单价：人民币 / 百万 token。 */
    private static final BigDecimal DEFAULT_INPUT = BigDecimal.valueOf(2);
    private static final BigDecimal DEFAULT_OUTPUT = BigDecimal.valueOf(8);

    private final Activity host;
    private final Panel panel;
    private final SharedPreferences prices;

    UsagePage(Activity host, Panel panel) {
        this.host = host;
        this.panel = panel;
        prices = host.getSharedPreferences("model_prices", Activity.MODE_PRIVATE);
    }

    private String getString(int id, Object... args) { return host.getString(id, args); }

    void render() {
        panel.body.removeAllViews();
        TextView total = panel.text("",18,true);
        BigDecimal sum = BigDecimal.ZERO;
        Journal db = Journal.get(host);
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT base,model,input,output,unknowns FROM usage ORDER BY model",null)) {
            if (c.getCount()==0) panel.text(getString(R.string.no_usage),16,false);
            while(c.moveToNext()) {
                String base=c.getString(0), model=c.getString(1);
                String key=base+"\n"+model;
                BigDecimal[] rate=rateFor(key);
                long in=c.getLong(2), out=c.getLong(3);
                panel.text(model,18,true);
                panel.text(base+"\n"+getString(R.string.token_counts, in, out),15,false);
                if(c.getLong(4)>0) panel.text(getString(R.string.unknown_usage, c.getLong(4)),14,false);
                if (ChatGpt.NAME.equals(base)) {
                    panel.action(getString(R.string.chat_usage), v -> ChatGptSettings.openUsage(host));
                    continue;
                }
                BigDecimal cost=BigDecimal.valueOf(in).multiply(rate[0])
                        .add(BigDecimal.valueOf(out).multiply(rate[1]))
                        .movePointLeft(6);
                panel.text(getString(R.string.model_cost, cost.setScale(4,RoundingMode.HALF_UP).toPlainString(), trim(rate[0]), trim(rate[1])),16,true);
                panel.action(getString(R.string.price_edit),v->editPrices(key,rate));
                sum=sum.add(cost);
            }
        }
        if (sum.signum()>0) total.setText(getString(R.string.total_cost, sum.setScale(2,RoundingMode.HALF_UP).toPlainString()));
        else total.setVisibility(android.view.View.GONE);

        panel.text(getString(R.string.usage_help, trim(DEFAULT_INPUT), trim(DEFAULT_OUTPUT)),14,false);
    }

    private BigDecimal[] rateFor(String key) {
        java.util.Map<String, ?> stored = prices.getAll();
        return new BigDecimal[]{
                storedRate(stored.get(key+"/in"), DEFAULT_INPUT),
                storedRate(stored.get(key+"/out"), DEFAULT_OUTPUT)};
    }

    static BigDecimal storedRate(Object stored, BigDecimal fallback) {
        if (!(stored instanceof String || stored instanceof Float)) return fallback;
        try {
            BigDecimal rate = new BigDecimal(stored.toString());
            return rate.signum() >= 0 ? rate : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String trim(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private void editPrices(String key, BigDecimal[] current) {
        LinearLayout fields=new LinearLayout(host);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(panel.dp(20),0,panel.dp(20),0);
        EditText in=priceField(fields,getString(R.string.input_price),trim(current[0]));
        EditText out=priceField(fields,getString(R.string.output_price),trim(current[1]));
        AlertDialog dialog=new AlertDialog.Builder(host).setTitle(getString(R.string.price_unit)).setView(fields)
                .setNegativeButton(getString(R.string.cancel),null)
                .setNeutralButton(getString(R.string.defaults),null)
                .setPositiveButton(getString(R.string.save),null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            prices.edit().remove(key+"/in").remove(key+"/out").apply();
            dialog.dismiss();render();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String a=in.getText().toString().trim(), b=out.getText().toString().trim();
            String pattern="[0-9]{1,9}(\\.[0-9]{1,9})?";
            if(!a.matches(pattern)){in.setError(getString(R.string.invalid_price));return;}
            if(!b.matches(pattern)){out.setError(getString(R.string.invalid_price));return;}
            prices.edit().putString(key+"/in",a)
                    .putString(key+"/out",b).apply();
            dialog.dismiss();render();
        });
    }

    private EditText priceField(LinearLayout parent,String label,String value) {
        TextView title=new TextView(host); title.setText(label);parent.addView(title);
        EditText field=new EditText(host);
        field.setSingleLine();field.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(value);parent.addView(field);return field;
    }

}
