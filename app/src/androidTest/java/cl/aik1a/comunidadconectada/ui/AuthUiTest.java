package cl.aik1a.comunidadconectada.ui;
import org.junit.Rule;
import org.junit.Test;
import com.google.firebase.auth.FirebaseAuth;
import static org.junit.Assert.assertNull;
import androidx.test.rule.ActivityTestRule;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import cl.aik1a.comunidadconectada.R;
public class AuthUiTest {
    @Rule public ActivityTestRule<MainActivity> activity=new ActivityTestRule<>(MainActivity.class);
    @Test public void emptyLoginShowsValidation() {
        onView(withId(R.id.login)).perform(click());
        onView(withId(R.id.status)).check(matches(withText("Escribe un correo válido.")));
    }
    @Test public void registrationRequiresName() {
        onView(withId(R.id.register)).perform(click());
        onView(withId(R.id.submit)).perform(scrollTo(),click());
        onView(withId(R.id.status)).check(matches(withText("Escribe un nombre de 1 a 80 caracteres.")));
        assertNull("P01: rejected form must not create Auth account",FirebaseAuth.getInstance().getCurrentUser());

        onView(withId(R.id.name)).perform(replaceText("Vecino UI"),closeSoftKeyboard());
        onView(withId(R.id.submit)).perform(scrollTo(),click());
        onView(withId(R.id.status)).check(matches(withText(
            "La vivienda debe tener entre 1 y 12 letras o números, por ejemplo 311A.")));
        assertNull("P01: missing dwelling cannot create user",FirebaseAuth.getInstance().getCurrentUser());

        onView(withId(R.id.home)).perform(replaceText("311A"),closeSoftKeyboard());
        onView(withId(R.id.submit)).perform(scrollTo(),click());
        onView(withId(R.id.status)).check(matches(withText("Escribe un correo válido.")));
        assertNull("P01: missing email cannot create user",FirebaseAuth.getInstance().getCurrentUser());

        onView(withId(R.id.email)).perform(replaceText("vecino@example.test"),closeSoftKeyboard());
        onView(withId(R.id.submit)).perform(scrollTo(),click());
        onView(withId(R.id.status)).check(matches(withText(
            "La contraseña debe tener entre 6 y 128 caracteres.")));
        assertNull("P01: missing password cannot create user",FirebaseAuth.getInstance().getCurrentUser());
    }
}
