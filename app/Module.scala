import com.google.inject.AbstractModule
import repositories.UserDao

class Module extends AbstractModule {
  override def configure(): Unit = {
    bind(classOf[services.UploadStorage]).to(classOf[services.PostgresStorage])
    bind(classOf[domain.Uploads]).to(classOf[repositories.UploadDao])
    bind(classOf[services.Runner]).asEagerSingleton()
    bind(classOf[repositories.Sessions]).to(classOf[repositories.SessionDao])
    bind(classOf[repositories.Refresh]).to(classOf[repositories.RefreshDao])
    bind(classOf[domain.Users]).to(classOf[UserDao])
    bind(classOf[domain.Readiness]).to(classOf[UserDao])
  }
}
